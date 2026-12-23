package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.Receipt
import kotlin.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 双子が今答えている、利用者の発言。
 *
 * [heardBefore] は、その前の双子の返事が最後まで届いていたか。
 * 届いていなければ、前の返事で聞いたことへの答えとはみなさない。[messageId] は、議事録の行の番号。
 */
data class Answered(val at: Instant, val heardBefore: Boolean, val messageId: Long? = null)

/** AI が道具に渡した値がおかしい。 */
internal class BadValue(message: String) : Exception(message)

/** [name] の値。渡されていなければ null。 */
internal fun JsonObject.value(name: String): JsonPrimitive? {
    val value = this[name] ?: return null
    if (value is JsonNull) return null
    return value as? JsonPrimitive ?: throw BadValue("$name の形")
}

/** [name] の値の一覧。渡されていなければ空。 */
internal fun JsonObject.values(name: String): List<JsonPrimitive> {
    val value = this[name] ?: return emptyList()
    if (value is JsonNull) return emptyList()
    val items = value as? JsonArray ?: throw BadValue("$name の形")
    return items.map { it as? JsonPrimitive ?: throw BadValue("$name の形") }
}

/** 受付票を、AI が読める言葉にする。 */
internal fun Receipt<*>.reason(): String = when (this) {
    is Receipt.Done -> "できた"
    is Receipt.Rejected -> "できなかった。理由: $reason"
    is Receipt.NeedsConfirmation -> "確認が要る: $reason"
    is Receipt.Failed -> "失敗した。もう一度頼んでもらう"
}
