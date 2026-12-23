package io.github.koyatofu.astr.core.notify

import kotlin.time.Instant

/** 聞かないモード中であることを、通知で見せる部品。 */
interface QuietNotifier {
    /** [until] が null なら、解除するまで。[releasable]（確認なしで解除できる）のときだけ「解除」を付ける。 */
    fun show(until: Instant?, releasable: Boolean)

    fun hide()
}
