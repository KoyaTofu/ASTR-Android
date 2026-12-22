package io.github.koyatofu.astr.ui

import io.github.koyatofu.astr.arch.remote.Receipt

/** 断られたか失敗した理由。できたら null。 */
internal fun Receipt<Unit>.problem(): String? = when (this) {
    is Receipt.Done -> null
    is Receipt.Rejected -> reason
    is Receipt.NeedsConfirmation -> reason
    is Receipt.Failed -> "保存できない"
}
