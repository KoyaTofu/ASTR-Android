package io.github.koyatofu.astr.core.ai

import io.github.koyatofu.astr.data.conversation.FailureCause

/** AI が答えられないときの、決まった文（C1-7）。AI もネットも使わずに出せる。 */
object FallbackLines {
    /** 途中まで届いた返事の終わりに付ける印。 */
    const val CUT_MARK = "（途中で止まりました）"

    /** 道具を使う回数が上限に届いたときに、返事の終わりに足す文。 */
    const val OVERLOADED = "ごめん、今いっぱいいっぱいなんだ。少しずつ頼んでくれる？"

    fun lineFor(cause: FailureCause): String = when (cause) {
        FailureCause.NO_NETWORK -> "今ネットにつながっていないみたい。つながったら、また話そう。"

        FailureCause.DEADLINE, FailureCause.UNAVAILABLE, FailureCause.BROKEN_RESPONSE ->
            "ごめん、失敗した。もう一回やって"

        FailureCause.API_KEY_REJECTED -> "API キーが使えないみたい。設定を確かめてね。"

        FailureCause.NO_CREDIT -> "Claude の残高がなくなったみたい。Console で確かめてね。"

        FailureCause.SPEND_LIMIT -> "今月の上限に達したみたい。Console で確かめてね。"

        FailureCause.INTERRUPTED -> "さっきの話、途中で止まっちゃった。もう一度言ってくれる？"

        FailureCause.SUPERSEDED -> "（次の返事で、まとめて答えるね）"
    }
}
