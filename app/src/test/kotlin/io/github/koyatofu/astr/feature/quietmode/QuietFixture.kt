package io.github.koyatofu.astr.feature.quietmode

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.notify.QuietNotifier
import io.github.koyatofu.astr.core.time.TimetableCalculator
import io.github.koyatofu.astr.core.time.WakeScheduler
import io.github.koyatofu.astr.data.quiet.FakeQuietStatusRepository
import io.github.koyatofu.astr.data.timetable.EntryKind
import io.github.koyatofu.astr.data.timetable.FakeTimetableRepository
import io.github.koyatofu.astr.data.timetable.TimetableEntry
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.time.Instant
import kotlin.time.toKotlinInstant

/** 頼まれた時刻を覚えておく。 */
class FakeWakeScheduler : WakeScheduler {
    var quietAt: Instant? = null

    override fun wakeQuietAt(at: Instant?) {
        quietAt = at
    }

    var exact = true
    var failTimers = false
    val timers = mutableMapOf<Long, Instant>()
    var timerSyncAt: Instant? = null

    override fun canWakeExactly() = exact

    override fun wakeTimerAt(id: Long, at: Instant): Result<Unit> {
        if (failTimers) return Result.failure(IllegalStateException("頼めない"))
        timers[id] = at
        return Result.success(Unit)
    }

    override fun cancelTimer(id: Long) {
        timers -= id
    }

    override fun wakeTimerSyncAt(at: Instant) {
        timerSyncAt = at
    }
}

/** 出ている通知を覚えておく。 */
class FakeQuietNotifier : QuietNotifier {
    data class Shown(val until: Instant?, val releasable: Boolean)

    var shown: Shown? = null

    override fun show(until: Instant?, releasable: Boolean) {
        shown = Shown(until, releasable)
    }

    override fun hide() {
        shown = null
    }
}

/** 本物の聞かないモードの機能に、フェイクの部品とデータをつないだもの。 */
class QuietFixture(
    val clock: FakeClock = FakeClock(at("09:00")),
    var mode: ModeController = ModeController(clock)
) {
    val saved = FakeQuietStatusRepository()
    val timetables = FakeTimetableRepository()
    val waker = FakeWakeScheduler()
    val notifier = FakeQuietNotifier()
    var zone = ZONE
    val calculator = TimetableCalculator { zone }
    var feature = create()

    /** アプリが動き直したことにする。保存したものだけが残る。 */
    fun restart() {
        mode = ModeController(clock)
        feature = create()
    }

    private fun create() =
        QuietModeFeature(saved, timetables, calculator, mode, waker, notifier, clock)

    suspend fun addQuietTime(start: String, end: String) {
        timetables.saveEntry(quietEntry(start, end)).getOrThrow()
    }

    companion object {
        val ZONE: ZoneId = ZoneId.of("Asia/Tokyo")

        /** 水曜日。 */
        val DAY: LocalDate = LocalDate.of(2026, 12, 23)

        fun at(time: String, date: LocalDate = DAY): Instant =
            date.atTime(LocalTime.parse(time)).atZone(ZONE).toInstant().toKotlinInstant()

        fun quietEntry(
            start: String,
            end: String,
            days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
            kind: EntryKind = EntryKind.QUIET
        ) = TimetableEntry(
            kind = kind,
            days = days,
            start = LocalTime.parse(start),
            end = LocalTime.parse(end)
        )
    }
}
