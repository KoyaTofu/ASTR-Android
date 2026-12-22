package io.github.koyatofu.astr.core.ai

import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.usage.TokenCounts
import kotlinx.serialization.json.JsonObject

/** API キー。ログや例外の文に出ないよう、文字にしても中身を出さない。 */
@JvmInline
value class ApiKey(val value: String) {
    override fun toString() = "ApiKey(****)"
}

/** AI への 1 回の頼みごと。 */
data class LlmRequest(
    val model: String,
    val system: List<PromptBlock>,
    val messages: List<LlmMessage>,
    val maxTokens: Int,
    val tools: List<LlmTool> = emptyList()
)

/** 指示の一部。[cached] なら、この塊の終わりにキャッシュの印を付ける。 */
data class PromptBlock(val text: String, val cached: Boolean = false)

/** AI に送る会話の 1 件。[cached] なら、この件の終わりにキャッシュの印を付ける。 */
data class LlmMessage(
    val role: Role,
    val text: String,
    val cached: Boolean = false,
    /** AI が選んだ道具。双子の側の 1 件に付ける。 */
    val toolCalls: List<LlmEvent.ToolCall> = emptyList(),
    /** 道具の結果。ユーザーの側の 1 件に付け、同じ番号で返す。 */
    val toolResults: List<LlmToolResult> = emptyList()
) {
    /**
     * Messages API の `role` の値。API の呼び方に合わせた送るための型。
     *
     * 議事録に保存する話者（`Speaker`）とは分けている。保存の形と API の形の片方を変えても、
     * もう片方が壊れないようにするため。議事録から送るものを作るときに変換する。
     */
    enum class Role { USER, ASSISTANT }
}

/** AI が使える道具。[inputSchema] は JSON Schema。 */
data class LlmTool(val name: String, val description: String, val inputSchema: JsonObject)

/** 道具の結果。[callId] は [LlmEvent.ToolCall.id]、[text] は受付票を言葉にしたもの。 */
data class LlmToolResult(val callId: String, val text: String)

/** 失敗の原因と、調べるための短い説明。説明に API キーや発言の中身は入れない。 */
data class LlmFailure(val cause: FailureCause, val detail: String)

/** 返事の流れで届くもの。最後は必ず [Completed] か [Failed] で終わる。 */
sealed interface LlmEvent {
    data class TextDelta(val text: String) : LlmEvent

    /** AI が道具を選んだ。[id] は、結果を返すときに付ける番号。 */
    data class ToolCall(val id: String, val name: String, val input: JsonObject) : LlmEvent

    data class Completed(val stopReason: String?, val tokens: TokenCounts) : LlmEvent

    data class Failed(val failure: LlmFailure) : LlmEvent
}

sealed interface ApiKeyCheck {
    data object Valid : ApiKeyCheck

    data class Invalid(val failure: LlmFailure) : ApiKeyCheck
}
