package io.github.koyatofu.astr.feature.alarm

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.core.StatefulCore
import io.github.koyatofu.astr.core.alarm.AlarmRinger
import io.github.koyatofu.astr.core.notify.TimerNotifier
import io.github.koyatofu.astr.core.time.TimetableCalculator
import io.github.koyatofu.astr.data.timer.SavedTimer
import io.github.koyatofu.astr.data.timer.TimerRepository
import io.github.koyatofu.astr.data.timetable.FakeTimetableRepository
import io.github.koyatofu.astr.feature.quietmode.FakeWakeScheduler
import io.github.koyatofu.astr.feature.quietmode.QuietFixture
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.delay

/** メモリの上のタイマー。 */
class FakeTimerRepository : TimerRepository {
    var rows = listOf<SavedTimer>()
    var failReads = false
    var failRemoves = false
    var failAdds = false

    /** 足した後、番号を返すまでの遅さ。 */
    var addDelay: Duration = 0.milliseconds
    var readDelay: Duration = 0.milliseconds
    private var nextId = 1L

    override suspend fun read(): Result<List<SavedTimer>> {
        delay(readDelay)
        if (failReads) return Result.failure(IOException("読めない"))
        return Result.success(rows.sortedBy { it.dueAt })
    }

    override suspend fun add(label: String?, dueAt: Instant): Result<Long> {
        if (failAdds) return Result.failure(IOException("書けない"))
        val id = nextId++
        rows = rows + SavedTimer(id, label, dueAt)
        delay(addDelay)
        return Result.success(id)
    }

    override suspend fun remove(ids: Collection<Long>): Result<Unit> {
        if (failRemoves) return Result.failure(IOException("書けない"))
        rows = rows.filter { it.id !in ids }
        return Result.success(Unit)
    }
}

/** 音を出さず、鳴っているかだけを持つ。[rings] は、鳴らし始めた回数。 */
class FakeAlarmRinger :
    StatefulCore<Boolean>(false),
    AlarmRinger {
    var rings = 0

    override fun ring() {
        if (!state.value) rings++
        update { true }
    }

    override fun stop() = update { false }
}

class FakeTimerNotifier : TimerNotifier {
    val missed = mutableListOf<Long>()

    override fun showMissed(timer: SavedTimer) {
        missed += timer.id
    }
}

/** 本物のアラームの機能に、フェイクの部品とデータをつないだもの。 */
class TimerFixture(
    val clock: FakeClock,
    private val timetables: FakeTimetableRepository = FakeTimetableRepository(),
    val waker: FakeWakeScheduler = FakeWakeScheduler()
) {
    val saved = FakeTimerRepository()
    val ringer = FakeAlarmRinger()
    val notifier = FakeTimerNotifier()
    var feature = create()

    /** アプリが動き直したことにする。保存したものと、鳴っている音だけが残る。 */
    fun restart() {
        feature = create()
    }

    private fun create() = AlarmFeature(
        timetables,
        TimetableCalculator { QuietFixture.ZONE },
        saved,
        waker,
        ringer,
        notifier,
        clock
    )
}
