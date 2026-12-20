package io.github.koyatofu.astr.core.ai

import io.github.koyatofu.astr.data.conversation.FailureCause
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 仕様書の 5 章の表に合わせて、Anthropic の応答を失敗の原因に分ける。 */
internal object AnthropicFailures {
    private const val SPEND_LIMIT_CODE = "enforced_spend_limit_reached"

    /** HTTP の状態コードと、本文の `error` から分ける。 */
    fun fromStatus(status: Int, body: String): LlmFailure {
        val error = errorOf(body)
        val type = error.string("type")
        val code = (error?.get("details") as? JsonObject).string("error_code")
        val cause = when {
            status == 401 || status == 403 -> FailureCause.API_KEY_REJECTED
            status == 402 -> FailureCause.NO_CREDIT
            status == 429 && code == SPEND_LIMIT_CODE -> FailureCause.SPEND_LIMIT
            status == 429 || status == 529 || status >= 500 -> FailureCause.UNAVAILABLE
            else -> FailureCause.BROKEN_RESPONSE
        }
        return LlmFailure(cause, listOfNotNull("HTTP $status", type, code).joinToString(" "))
    }

    /** ストリームの途中で届いた `error` イベントから分ける。 */
    fun fromStreamError(data: JsonObject): LlmFailure {
        val type = (data["error"] as? JsonObject).string("type")
        val cause = when (type) {
            "overloaded_error", "api_error", "rate_limit_error" -> FailureCause.UNAVAILABLE
            else -> FailureCause.BROKEN_RESPONSE
        }
        return LlmFailure(cause, "stream error ${type ?: "unknown"}")
    }

    /** 通信の失敗から分ける。時間切れは締め切り、それ以外はネットにつながらないとみなす。 */
    fun fromIo(e: IOException): LlmFailure {
        val cause =
            if (e is InterruptedIOException) FailureCause.DEADLINE else FailureCause.NO_NETWORK
        return LlmFailure(cause, e::class.simpleName ?: "IOException")
    }

    fun broken(detail: String) = LlmFailure(FailureCause.BROKEN_RESPONSE, detail)

    private fun errorOf(body: String): JsonObject? = runCatching {
        Json.parseToJsonElement(body) as? JsonObject
    }.getOrNull()?.get("error") as? JsonObject

    private fun JsonObject?.string(key: String) =
        (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
}
