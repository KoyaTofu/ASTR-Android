package io.github.koyatofu.astr.agent

import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.ApiKey
import io.github.koyatofu.astr.core.ai.FallbackLines
import io.github.koyatofu.astr.core.ai.LlmClient
import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.core.ai.LlmMessage
import io.github.koyatofu.astr.core.ai.LlmRequest
import io.github.koyatofu.astr.core.ai.LlmToolResult
import io.github.koyatofu.astr.core.ai.PromptBuilder
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.conversation.ConversationRepository
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.Message
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.frontdesk.TwinFrontDesk
import io.github.koyatofu.astr.frontdesk.WaitingReply
import io.github.koyatofu.astr.remote.AiRemote
import io.github.koyatofu.astr.remote.AiToolbox
import io.github.koyatofu.astr.remote.Answered
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * 進行役。窓口係の状態を見て新しい発言に気づき、AI に考えさせ、返事を窓口係に渡す。
 *
 * AI を待つのは、この役だけ。返事、要約、性格の土台は別々に待ち、どれか 1 つで全体を止めない。
 */
@Singleton
class TwinAgent @Inject constructor(
    private val desk: TwinFrontDesk,
    private val llm: LlmClient,
    private val prompts: PromptBuilder,
    private val conversations: ConversationRepository,
    private val settings: SettingsRepository,
    private val usage: UsageMeter,
    private val toolbox: AiToolbox,
    private val remote: AiRemote,
    @param:ApplicationScope private val scope: CoroutineScope
) {
    private var folding: Job? = null

    // 最後まで届かなかった返事の中で、もう済ませた操作。次の返事が、同じことを二度しないように伝える
    private val finishedTools = CopyOnWriteArrayList<String>()

    // 最後まで届いた返事の番号。ここまでの発言には、もう答えた
    @Volatile
    private var answeredUntil: Long? = null

    /** 見張りを始める。アプリが動き出したときに 1 回だけ呼ぶ。 */
    fun start() {
        scope.launch {
            var last: Job? = null
            desk.state.map { it.waiting to it.inVoice }
                .distinctUntilChangedBy { (waiting, _) -> waiting?.id }
                .collect { (waiting, inVoice) ->
                    // 待たれなくなった返事は、AI への呼び出しも止める
                    val before = last
                    before?.cancel()
                    if (waiting != null) {
                        last = scope.launch {
                            // 始めた操作は最後まで行うので、終わるのを待ってから考え始める
                            before?.join()
                            answer(waiting, inVoice)
                        }
                    }
                    if (waiting == null) desk.state.value.sessionId?.let(::foldLater)
                }
        }
        scope.launch { watchPersonality() }
    }

    // region 返事

    private suspend fun answer(reply: WaitingReply, inVoice: Boolean) {
        val progress = Progress()
        val cause = try {
            converse(reply, inVoice, progress)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            FailureCause.BROKEN_RESPONSE
        } catch (_: Exception) {
            FailureCause.BROKEN_RESPONSE
        }
        // 返事を閉じると、この処理は止められる。最初のあいさつを済ませるところまでは続ける
        withContext(NonCancellable) {
            if (cause != null) {
                desk.failReply(reply.id, cause)
            } else if (desk.finishReply(reply.id) is Receipt.Done && progress.spoke) {
                answeredUntil = reply.id
                // 打ち切った返事では、済ませた操作を伝えていない。次の返事に引き継ぐ
                if (!progress.overloaded) finishedTools.clear()
                finishIntroduction()
            }
        }
    }

    // 済ませられなければ、次の返事の後に押し直す
    private suspend fun finishIntroduction() {
        try {
            val config = withTimeoutOrNull(READ_LIMIT) { settings.settings.first() } ?: return
            if (config.setup.awaitsIntroduction) remote.finishIntroduction()
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
        }
    }

    /** 道具を使い終えるまで AI に聞く。失敗したら、その原因を返す。 */
    private suspend fun converse(
        reply: WaitingReply,
        inVoice: Boolean,
        progress: Progress
    ): FailureCause? {
        val config = settings.settings.first()
        if (config.setup.consentedAt == null) return FailureCause.API_KEY_REJECTED
        val key = apiKey() ?: return FailureCause.API_KEY_REJECTED
        val session = conversations.observeSession(reply.sessionId).first()
            ?: return FailureCause.BROKEN_RESPONSE
        val history = conversations.observeMessages(reply.sessionId).first()
        var request = prompts.conversationRequest(
            config,
            session,
            history,
            inVoice,
            toolbox.tools,
            toolbox.situation(),
            toolbox.knowledge(),
            finishedTools.toList(),
            answeredUntil
        )
        val answered = history.answeredBy(reply)
        var retried = false
        repeat(MAX_ROUNDS) {
            val round = ask(key, request, UsagePurpose.CONVERSATION) { sentence ->
                if (sentence.isNotBlank()) progress.spoke = true
                desk.addSentence(reply.id, sentence)
            }
            if (!retried && round.isWorthRetrying(mayBeEmpty = progress.spoke)) {
                retried = true
                delay(RETRY_GAP)
                return@repeat
            }
            round.failure?.let { return it.cause }
            if (round.calls.isEmpty()) return null
            val results = round.calls.map { LlmToolResult(it.id, use(reply, it, answered)) }
            // 操作の間に待たれなくなっていたら、続きは聞かない
            currentCoroutineContext().ensureActive()
            // あいさつが済んでいれば、終えるだけの道具で聞き直さない
            if (progress.spoke &&
                round.calls.all { it.name == PromptBuilder.END_CONVERSATION_NAME }
            ) {
                return null
            }
            request = request.copy(
                messages = request.messages + listOf(
                    LlmMessage(LlmMessage.Role.ASSISTANT, round.text, toolCalls = round.calls),
                    LlmMessage(LlmMessage.Role.USER, "", toolResults = results)
                )
            )
        }
        // 黙って終わると、頼みが済んだのか分からない
        progress.spoke = true
        progress.overloaded = true
        desk.addSentence(reply.id, FallbackLines.OVERLOADED)
        return null
    }

    /**
     * 何も届かないまま失敗したか。1 つの返事で一度だけ、自動でやり直す。利用者が直すまで変わらない失敗は、やり直さない。
     *
     * もう話した後なら（[mayBeEmpty]）、空で終わっても失敗ではない。
     */
    private fun Round.isWorthRetrying(mayBeEmpty: Boolean): Boolean {
        val cause = failure?.cause
        return isEmpty && if (cause == null) !mayBeEmpty else cause in RETRIED_CAUSES
    }

    // 後から来た発言ではなく、この返事が答えている発言
    private fun List<Message>.answeredBy(reply: WaitingReply): Answered? {
        val index = indexOfLast { it.speaker == Speaker.USER && it.id < reply.id }
        val utterance = getOrNull(index) ?: return null
        val before = take(index).lastOrNull { it.speaker == Speaker.AI }
        return Answered(utterance.createdAt, before?.status == MessageStatus.OK, utterance.id)
    }

    // 始めた操作は、返事が待たれなくなっても最後まで行う
    private suspend fun use(
        reply: WaitingReply,
        call: LlmEvent.ToolCall,
        answered: Answered?
    ): String = withContext(NonCancellable) {
        if (call.name == PromptBuilder.END_CONVERSATION_NAME) {
            val sleep = call.input["sleep"]?.jsonPrimitive?.booleanOrNull ?: false
            when (desk.endConversation(reply.id, sleep)) {
                is Receipt.Done -> "会話を終える。短くあいさつして"
                else -> "もう終わっている"
            }
        } else {
            toolbox.run(call, answered).also {
                if (toolbox.changes(call)) finishedTools += "${call.name} ${call.input}：$it"
            }
        }
    }

    /** 1 つの返事の進み具合。[overloaded] は、聞く回数の上限で打ち切ったか。 */
    private class Progress {
        var spoke = false
        var overloaded = false
    }

    private class Round(
        val text: String,
        val calls: List<LlmEvent.ToolCall>,
        val failure: LlmFailure?
    ) {
        val isEmpty get() = text.isBlank() && calls.isEmpty()
    }

    /** AI に 1 回聞く。文は区切れるたびに [onSentence] へ渡し、使ったトークン数を記録する。 */
    private suspend fun ask(
        key: ApiKey,
        request: LlmRequest,
        purpose: UsagePurpose,
        onSentence: suspend (String) -> Unit
    ): Round {
        val splitter = SentenceSplitter()
        val text = StringBuilder()
        val calls = mutableListOf<LlmEvent.ToolCall>()
        var failure: LlmFailure? = null
        llm.stream(key, request).collect { event ->
            when (event) {
                is LlmEvent.TextDelta -> {
                    text.append(event.text)
                    splitter.add(event.text).forEach { onSentence(it) }
                }

                is LlmEvent.ToolCall -> calls += event

                is LlmEvent.Completed -> record(purpose, request.model, event)

                is LlmEvent.Failed -> failure = event.failure
            }
        }
        splitter.flush()?.let { onSentence(it) }
        return Round(text.toString(), calls, failure)
    }

    // endregion

    // 書き込みが遅くても、記録できなくても、返事は待たせない
    private fun record(purpose: UsagePurpose, model: String, done: LlmEvent.Completed) {
        scope.launch {
            try {
                usage.record(purpose, model, done.tokens)
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
            }
        }
    }

    // region 要約

    private fun foldLater(sessionId: Long) {
        if (folding?.isActive == true) return
        folding = scope.launch {
            try {
                // 話を忘れて要約を捨てた後は、古い往復がたまっているので、追いつくまで続ける
                do {
                    val folded = withTimeoutOrNull(SUMMARY_LIMIT) { fold(sessionId) } == true
                } while (folded)
            } catch (_: Exception) {
                // まとめられなくても、そのままの往復を送り続ける。次の往復でやり直す
                currentCoroutineContext().ensureActive()
            }
        }
    }

    /** 古い往復をまとめて保存できたら true。 */
    private suspend fun fold(sessionId: Long): Boolean {
        val config = settings.settings.first()
        if (config.setup.consentedAt == null) return false
        val session = conversations.observeSession(sessionId).first() ?: return false
        val history = conversations.observeMessages(sessionId).first()
        val plan = prompts.foldPlan(config, session, history) ?: return false
        val key = apiKey() ?: return false
        val request = prompts.summaryRequest(config, session, plan)
        val round = ask(key, request, UsagePurpose.SUMMARY) {}
        if (round.failure != null || round.text.isBlank()) return false
        val saved = desk.saveSummary(
            sessionId,
            round.text.trim(),
            plan.summarizedMessageId,
            sources = plan.messages.map { it.id },
            basedOn = session.summarizedMessageId
        )
        return saved is Receipt.Done
    }

    // endregion

    // region 性格の土台

    /** 性格の質問の答えがあり、土台がまだなければ作る。きっかけは、[Wish] が変わったときだけ。 */
    private suspend fun watchPersonality() {
        combine(settings.settings, settings.hasApiKey) { config, hasKey ->
            Wish(
                answers = config.twin.answers,
                ready = config.twin.personality == null &&
                    hasKey &&
                    config.setup.consentedAt != null
            )
        }
            .distinctUntilChanged()
            // 読めなくなったら、次にアプリが動き出すまで見ない
            .catch { }
            .collectLatest { if (it.ready && !it.answers.isEmpty) think(it.answers) }
    }

    /** 性格の土台を作るかを決める組。[ready] は、土台がまだなく、API キーと同意があること。 */
    private data class Wish(val answers: PersonalityAnswers, val ready: Boolean)

    private suspend fun think(answers: PersonalityAnswers) {
        try {
            withTimeoutOrNull(PERSONALITY_LIMIT) {
                val key = apiKey() ?: return@withTimeoutOrNull
                val model = settings.settings.first().model
                val request = prompts.personalityRequest(model, answers)
                val round = ask(key, request, UsagePurpose.PERSONALITY) {}
                if (round.failure != null || round.text.isBlank()) return@withTimeoutOrNull
                // 届いた文は、頼みが止められても保存する。古い答えの文なら、機能が断る
                withContext(NonCancellable) { remote.savePersonality(answers, round.text) }
            }
        } catch (_: Exception) {
            // 作れなくても、答えの文をそのまま使って話せる
            currentCoroutineContext().ensureActive()
        }
    }

    // endregion

    private suspend fun apiKey(): ApiKey? = settings.readApiKey().getOrNull()?.let(::ApiKey)

    private companion object {
        /** 1 つの返事で AI に聞く回数の上限。道具の呼び出しが終わらなくなるのを防ぐ。 */
        const val MAX_ROUNDS = 5

        /** 自動でやり直す失敗。 */
        val RETRIED_CAUSES = setOf(
            FailureCause.NO_NETWORK,
            FailureCause.UNAVAILABLE,
            FailureCause.BROKEN_RESPONSE
        )
        val RETRY_GAP = 500.milliseconds
        val READ_LIMIT = 2.seconds
        val SUMMARY_LIMIT = 60.seconds
        val PERSONALITY_LIMIT = 60.seconds
    }
}
