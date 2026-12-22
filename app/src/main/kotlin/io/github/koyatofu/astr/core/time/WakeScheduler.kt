package io.github.koyatofu.astr.core.time

import kotlin.time.Instant

/** 決めた時刻に、アプリを起こしてもらう部品（C3-3）。 */
interface WakeScheduler {
    /** 聞かないモードを見直す時刻。前の頼みは置き換わる。null なら取り消す。数分遅れることがある。 */
    fun wakeQuietAt(at: Instant?)

    /** 時刻ちょうどに起こせるか。Android の「アラームとリマインダー」の権限で決まる。 */
    fun canWakeExactly(): Boolean

    /** タイマーの時刻。番号ごとに 1 つで、前の頼みは置き換わる。[canWakeExactly] でなければ、遅れることがある。 */
    fun wakeTimerAt(id: Long, at: Instant): Result<Unit>

    fun cancelTimer(id: Long)

    /** タイマーを合わせ直せなかったときに、もう一度合わせる時刻。 */
    fun wakeTimerSyncAt(at: Instant)
}
