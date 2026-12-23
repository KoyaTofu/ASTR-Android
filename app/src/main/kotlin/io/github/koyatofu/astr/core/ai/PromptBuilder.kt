package io.github.koyatofu.astr.core.ai

import io.github.koyatofu.astr.data.conversation.ChatSession
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.Message
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.settings.AstrSettings
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import javax.inject.Provider
import kotlin.time.toJavaInstant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * AI に送るものを、仕様書の 6 章の順に組み立てる部品。状態は持たない。
 *
 * 1. 双子への指示と道具の説明（毎回同じ。キャッシュの印を付ける）
 * 2. 双子の設定と、覚えていること（変えたときだけ変わる。キャッシュの印を付ける）
 * 3. 会話セッションの要約（まとめ直すときだけ変わる。キャッシュの印を付ける）
 * 4. 直近の往復（そのまま）
 * 5. 今の発言（キャッシュの印を付け、次の回に 4 と合わせて安く読めるようにする）
 *
 * キャッシュの印は、1 回に 4 つまでしか付けられない。
 *
 * 声の会話中かどうかは毎回変わりうるので、印の後ろに置く。
 */
class PromptBuilder @Inject constructor(private val zone: Provider<ZoneId>) {

    /**
     * 会話の返事を頼む中身を作る。
     *
     * [history] は会話セッションの議事録で、最後の行が今の発言。
     * 要約済みの行、返事待ちの行、失敗した返事は送らない。
     * 利用者の発言がまだ 1 つもなければ、最初のあいさつを頼む。
     * [situation] は、動いているタイマーなどの今の様子。[knowledge] は、ユーザーについて覚えていること。
     * [finishedTools] は、途中で終わった返事の中で、もう済ませた操作。
     * [answeredUntil] までの発言には、もう答えた。その返事を忘れて消えていても、答え直さない。
     * 発言の頭に、発言した時刻を付ける。今の時刻を指示に入れると、毎回キャッシュが外れるため。
     */
    fun conversationRequest(
        settings: AstrSettings,
        session: ChatSession,
        history: List<Message>,
        inVoice: Boolean,
        tools: List<LlmTool> = emptyList(),
        situation: String? = null,
        knowledge: String? = null,
        finishedTools: List<String> = emptyList(),
        answeredUntil: Long? = null
    ): LlmRequest = LlmRequest(
        model = settings.model,
        system = listOfNotNull(
            PromptBlock(INSTRUCTION, cached = true),
            PromptBlock(
                listOfNotNull(TwinPrompt.settings(settings.twin), knowledge).joinToString("\n\n"),
                cached = true
            ),
            session.summary?.let { PromptBlock("$SUMMARY_HEADER\n$it", cached = true) },
            PromptBlock(
                listOfNotNull(
                    if (inVoice) VOICE_MODE else TEXT_MODE,
                    situation,
                    finishedTools.ifEmpty { null }
                        ?.joinToString("\n", prefix = "$FINISHED_TOOLS\n"),
                    heldUtterances(
                        unsummarized(session, history).filter { it.id > (answeredUntil ?: 0) }
                    ).ifEmpty { null }?.let { held ->
                        held.joinToString("\n", prefix = "$HELD\n", postfix = "\n$HELD_RULE") {
                            "・${it.sentText()}"
                        }
                    },
                    GREETING.takeIf { history.none { it.speaker == Speaker.USER } }
                ).joinToString("\n")
            )
        ),
        messages = unsummarized(session, history)
            .filter { it.isSendable() }
            .map { LlmMessage(it.speaker.toRole(), it.sentText()) }
            .let { sent ->
                // AI への頼みは、利用者の文から始める決まりがある
                val opened = sent.firstOrNull()?.role == LlmMessage.Role.USER
                if (opened) sent else listOf(OPENING) + sent
            }
            .let { sent ->
                sent.dropLast(1) + listOfNotNull(sent.lastOrNull()?.copy(cached = true))
            },
        maxTokens = if (inVoice) settings.replyMaxTokensVoice else settings.replyMaxTokensText,
        tools = listOf(END_CONVERSATION) + tools
    )

    /**
     * 今の発言より前の、まだ答えていない発言。考えている途中や話している途中に、次の発言が来たもの。
     *
     * 最後まで答えた返事が出てくるまで、さかのぼって集める。
     */
    private fun heldUtterances(rows: List<Message>): List<Message> {
        val held = ArrayDeque<Message>()
        var superseded = false
        for (row in rows.take(
            rows.indexOfLast {
                it.speaker == Speaker.USER
            }.coerceAtLeast(0)
        ).asReversed()) {
            if (row.speaker == Speaker.USER) {
                if (superseded) held.addFirst(row)
                superseded = false
            } else {
                if (row.status == MessageStatus.OK) break
                superseded = row.failure == FailureCause.SUPERSEDED
            }
        }
        return held
    }

    /**
     * 要約に回す往復を決める。返事を受け取り終えた後に呼ぶ。
     *
     * 返事まで終わった往復を数え、「直近履歴往復数 + 要約単位往復数」に達したら、古い方から
     * 要約単位往復数だけを返す。まだなら null。1 往復は、ユーザーの発言 1 つとその返事。
     * 返事のない発言（返事待ちの今の発言など）は数えない。失敗した返事は要約にも入れない。
     */
    fun foldPlan(settings: AstrSettings, session: ChatSession, history: List<Message>): FoldPlan? {
        val rows = unsummarized(session, history).filter { it.status != MessageStatus.PENDING }
        val lastReply = rows.indexOfLast { it.speaker == Speaker.AI }
        val answered = rows.take(lastReply + 1)
        val turnStarts = answered.indices.filter { answered[it].speaker == Speaker.USER }
        if (turnStarts.size < settings.recentHistoryTurns + settings.summaryBatchTurns) return null
        val folded = answered.take(turnStarts[settings.summaryBatchTurns])
        return FoldPlan(
            messages = folded.filter { it.isSendable() },
            summarizedMessageId = folded.last().id
        )
    }

    /** 古い往復を、前の要約に足してまとめ直すよう頼む中身を作る。 */
    fun summaryRequest(settings: AstrSettings, session: ChatSession, plan: FoldPlan): LlmRequest {
        val lines = plan.messages.joinToString("\n") { row ->
            val who = if (row.speaker == Speaker.USER) "ユーザー" else "双子"
            "$who：${row.sentText()}"
        }
        val before = session.summary?.let { "$SUMMARY_HEADER\n$it\n\n" }.orEmpty()
        return LlmRequest(
            model = settings.model,
            system = listOf(PromptBlock(SUMMARY_INSTRUCTION)),
            messages = listOf(
                LlmMessage(LlmMessage.Role.USER, "${before}続きの会話：\n$lines")
            ),
            maxTokens = SUMMARY_MAX_TOKENS
        )
    }

    /** 性格の質問の答えを読んで、性格の土台を書くよう頼む中身を作る。 */
    fun personalityRequest(model: String, answers: PersonalityAnswers): LlmRequest = LlmRequest(
        model = model,
        system = listOf(PromptBlock(PERSONALITY_INSTRUCTION)),
        messages = listOf(LlmMessage(LlmMessage.Role.USER, TwinPrompt.answers(answers))),
        maxTokens = PERSONALITY_MAX_TOKENS
    )

    private fun Message.sentText(): String = when (speaker) {
        Speaker.USER ->
            "[${TIME.format(createdAt.toJavaInstant().atZone(zone.get()))}] $text"

        Speaker.AI -> text
    }

    private fun unsummarized(session: ChatSession, history: List<Message>): List<Message> {
        val until = session.summarizedMessageId ?: return history
        return history.filter { it.id > until }
    }

    private fun Message.isSendable() = status != MessageStatus.PENDING &&
        !(speaker == Speaker.AI && status == MessageStatus.FAILED)

    private fun Speaker.toRole() = when (this) {
        Speaker.USER -> LlmMessage.Role.USER
        Speaker.AI -> LlmMessage.Role.ASSISTANT
    }

    companion object {
        /** 会話を終える道具（T-1）の名前。リモコンのボタンではなく、進行役が扱う。 */
        const val END_CONVERSATION_NAME = "end_conversation"

        private const val INSTRUCTION =
            "あなたは ASTR の双子です。ユーザーの対等な相棒として、標準的な話し方で話します。" +
                "双子の設定があれば、その通りに話します。" +
                "覚えていることと食い違ったら、双子の設定を使います。\n" +
                "ユーザーと似ていても、少し違う視点を持ち、必要なときは自分の考えも伝えます。\n" +
                "声の会話中は、1〜3 文くらいの短い返事にします。" +
                "テキストの会話では、必要なら長く答えて構いません。\n" +
                "ユーザーが「おやすみ」「またね」などで会話を終える意思を示したら、" +
                "短くあいさつしてから end_conversation を使います。迷ったら使いません。\n" +
                "ユーザーの発言の頭の [ ] は、発言した時刻です。" +
                "今の時刻を知るために使い、返事には付けません。"
        private const val FINISHED_TOOLS =
            "途中で終わった返事の中で、もう済ませた操作。同じ頼みのために、もう一度しない："
        private const val HELD = "まだ答えていない、前の発言："
        private const val HELD_RULE =
            "今の発言への答えと、前の発言への答えを、1 つの返事にまとめます。" +
                "前の発言に答えるところは「前の話の答えは…」のように、どちらの話か分かるように言います。" +
                "「やめて」「もういい」などと言われた話には答えません。" +
                "今の発言が前の発言の言い直しや続きなら、分けずに 1 つの答えにします。"
        private const val SUMMARY_INSTRUCTION =
            "双子とユーザーの会話を、後で続きを話すために日本語で短くまとめます。" +
                "決まったこと、約束、名前、数、気持ちを残し、あいさつは省きます。" +
                "まとめた文だけを、500 字までで返します。"
        private const val GREETING =
            "これは、はじめての会話です。短く自己紹介をして、" +
                "声でも文字でも話せることを伝え、相手のことを 1 つ聞きます。"
        private val OPENING = LlmMessage(LlmMessage.Role.USER, "（はじめてアプリを開いた）")
        private const val PERSONALITY_INSTRUCTION =
            "ユーザーの相棒になる双子の性格を決めます。" +
                "ユーザーの答えを読み、双子の考え方と返し方のくせを日本語で書きます。" +
                "ユーザーと似ていても、少し違う視点を持つようにします。" +
                "口調や方言には触れません。書いた文だけを、200 字くらいで返します。"
        private const val PERSONALITY_MAX_TOKENS = 512
        private const val SUMMARY_MAX_TOKENS = 1_024
        private val TIME: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyy-MM-dd(E) HH:mm", Locale.JAPAN)
        private const val SUMMARY_HEADER = "ここまでの会話の要約："
        private const val VOICE_MODE = "今は声の会話中です。"
        private const val TEXT_MODE = "今はテキストの会話です。"

        private val END_CONVERSATION = LlmTool(
            name = END_CONVERSATION_NAME,
            description = "声の会話を終える。ユーザーが会話を終える意思を示したときだけ使う。",
            inputSchema = objectSchema(
                "sleep" to "ユーザーがこれから寝るなら true、寝ないなら false"
            )
        )

        private fun objectSchema(vararg booleans: Pair<String, String>): JsonObject =
            buildJsonObject {
                put("type", "object")
                put(
                    "properties",
                    buildJsonObject {
                        booleans.forEach { (name, description) ->
                            put(
                                name,
                                buildJsonObject {
                                    put("type", "boolean")
                                    put("description", description)
                                }
                            )
                        }
                    }
                )
                put("required", buildJsonArray { booleans.forEach { add(it.first) } })
            }
    }
}

/** 要約に回す行と、要約の後に要約済み議事録 ID にする値。 */
data class FoldPlan(val messages: List<Message>, val summarizedMessageId: Long)
