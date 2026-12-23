package io.github.koyatofu.astr.ui

import io.github.koyatofu.astr.arch.remote.Receipt

/** 失敗したときの言葉。何が起きたかではなく、利用者に何をしてほしいかを言う。 */
internal const val TRY_AGAIN = "ごめん、失敗した。もう一回やって"

/** 断られたか失敗したときに、画面に出す言葉。できたら null。 */
internal fun Receipt<Unit>.problem(): String? = when (this) {
    is Receipt.Done -> null
    is Receipt.Rejected -> notDone(reason)
    is Receipt.NeedsConfirmation -> notDone(reason)
    is Receipt.Failed -> TRY_AGAIN
}

internal fun notDone(reason: String) = "できなかったよ（$reason）"
