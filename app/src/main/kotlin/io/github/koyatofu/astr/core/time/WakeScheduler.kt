package io.github.koyatofu.astr.core.time

import kotlin.time.Instant

/** 決めた時刻に、アプリを起こしてもらう部品（C3-3）。 */
interface WakeScheduler {
    /** 聞かないモードを見直す時刻。前の頼みは置き換わる。null なら取り消す。数分遅れることがある。 */
    fun wakeQuietAt(at: Instant?)
}
