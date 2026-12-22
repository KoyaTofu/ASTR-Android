package io.github.koyatofu.astr.agent

import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.ApiKey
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
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.frontdesk.TwinFrontDesk
import io.github.koyatofu.astr.frontdesk.WaitingReply
import io.github.koyatofu.astr.remote.AiToolbox
import io.github.koyatofu.astr.remote.Answered
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
 * AI を待つのは、この役だけ。返事と要約は別々に待ち、どれか 1 つで全体を止めない。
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
    @param:ApplicationScope private val scope: CoroutineScope
) {
    private var folding: Job? = null

    /** 見張りを始める。アプリが動き出したときに 1 回だけ呼ぶ。 */
    fun start() {
        scope.launch {
            var answering: Job? = null
            desk.state.map { it.waiting to it.inVoice }
                .distinctUntilChangedBy { (waiting, _) -> waiting?.id }
                .collect { (waiting, inVoice) ->
                    // 待たれなくなった返事は、AI への呼び出しも止める
                    answering?.cancel()
                    answering = waiting?.let { scope.launch { answer(it, inVoice) } }
                    if (waiting == null) desk.state.value.sessionId?.let(::foldLater)
                }
        }
    }

    // region 返事

    private suspend fun answer(reply: WaitingReply, inVoice: Boolean) {
        val cause = try {
            converse(reply, inVoice)
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            FailureCause.BROKEN_RESPONSE
        } catch (_: Exception) {
            FailureCause.BROKEN_RESPONSE
        }
        if (cause == null) desk.finishReply(reply.id) else desk.failReply(reply.id, cause)
    }

    /** 道具を使い終えるまで AI に聞く。失敗したら、その原因を返す。 */
    private suspend fun converse(reply: WaitingReply, inVoice: Boolean): FailureCause? {
        val key = apiKey() ?: return FailureCause.API_KEY_REJECTED
        val session = conversations.observeSession(reply.sessionId).first()
            ?: return FailureCause.BROKEN_RESPONSE
        val history = conversations.observeMessages(reply.sessionId).first()
        var request = prompts.conversationRequest(
            settings.settings.first(),
            session,
            history,
            inVoice,
            toolbox.tools,
            toolbox.situation(),
            toolbox.knowledge()
        )
        val answered = history.answeredBy(reply)
        var spoke = false
        repeat(MAX_ROUNDS) {
            val round = ask(key, request, UsagePurpose.CONVERSATION) { sentence ->
                if (sentence.isNotBlank()) spoke = true
                desk.addSentence(reply.id, sentence)
            }
            round.failure?.let { return it.cause }
            if (round.calls.isEmpty()) return null
            val results = round.calls.map { LlmToolResult(it.id, use(reply, it, answered)) }
            // あいさつが済んでいれば、終えるだけの道具で聞き直さない
            if (spoke && round.calls.all { it.name == PromptBuilder.END_CONVERSATION_NAME }) {
                return null
            }
            request = request.copy(
                messages = request.messages + listOf(
                    LlmMessage(LlmMessage.Role.ASSISTANT, round.text, toolCalls = round.calls),
                    LlmMessage(LlmMessage.Role.USER, "", toolResults = results)
                )
            )
        }
        return null
    }

    // 後から来た発言ではなく、この返事が答えている発言
    private fun List<Message>.answeredBy(reply: WaitingReply): Answered? {
        val index = indexOfLast { it.speaker == Speaker.USER && it.id < reply.id }
        val utterance = getOrNull(index) ?: return null
        val before = take(index).lastOrNull { it.speaker == Speaker.AI }
        return Answered(utterance.createdAt, before?.status == MessageStatus.OK)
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
            toolbox.run(call, answered)
        }
    }

    private class Round(
        val text: String,
        val calls: List<LlmEvent.ToolCall>,
        val failure: LlmFailure?
    )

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
                withTimeoutOrNull(SUMMARY_LIMIT) { fold(sessionId) }
            } catch (_: Exception) {
                // まとめられなくても、そのままの往復を送り続ける。次の往復でやり直す
                currentCoroutineContext().ensureActive()
            }
        }
    }

    private suspend fun fold(sessionId: Long) {
        val config = settings.settings.first()
        val session = conversations.observeSession(sessionId).first() ?: return
        val history = conversations.observeMessages(sessionId).first()
        val plan = prompts.foldPlan(config, session, history) ?: return
        val key = apiKey() ?: return
        val request = prompts.summaryRequest(config, session, plan)
        val round = ask(key, request, UsagePurpose.SUMMARY) {}
        if (round.failure != null || round.text.isBlank()) return
        desk.saveSummary(sessionId, round.text.trim(), plan.summarizedMessageId)
    }

    // endregion

    private suspend fun apiKey(): ApiKey? = settings.readApiKey().getOrNull()?.let(::ApiKey)

    private companion object {
        /** 1 つの返事で AI に聞く回数の上限。道具の呼び出しが終わらなくなるのを防ぐ。 */
        const val MAX_ROUNDS = 5
        val SUMMARY_LIMIT = 60.seconds
    }
}
