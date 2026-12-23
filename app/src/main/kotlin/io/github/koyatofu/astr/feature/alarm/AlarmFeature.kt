package io.github.koyatofu.astr.feature.alarm

import io.github.koyatofu.astr.arch.feature.ConflictPolicy
import io.github.koyatofu.astr.arch.feature.Feature
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.alarm.AlarmRinger
import io.github.koyatofu.astr.core.notify.TimerNotifier
import io.github.koyatofu.astr.core.time.TimetableCalculator
import io.github.koyatofu.astr.core.time.WakeScheduler
import io.github.koyatofu.astr.data.timer.SavedTimer
import io.github.koyatofu.astr.data.timer.TimerRepository
import io.github.koyatofu.astr.data.timetable.TimetableEntry
import io.github.koyatofu.astr.data.timetable.TimetableRepository
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * アラームと時間割の機能（F-018〜F-024）。時間割は、画面も見張りも置き場の流れを直接見る。
 *
 * タイマーの音は受信口が先に鳴らし、ここでは後から状態を合わせる。
 */
@Singleton
class AlarmFeature @Inject constructor(
    private val timetables: TimetableRepository,
    private val calculator: TimetableCalculator,
    private val timers: TimerRepository,
    private val waker: WakeScheduler,
    private val ringer: AlarmRinger,
    private val notifier: TimerNotifier,
    private val clock: Clock
) : Feature<AlarmState>(AlarmState(), clock, NoConflict) {
    // 「もう鳴らさない」印。止めたのに行を消せなかったときも、鳴り直さないようにする
    private val silenced = ConcurrentHashMap.newKeySet<Long>()
    private val silencedDues = ConcurrentHashMap.newKeySet<Instant>()

    @Volatile
    private var silencedUntil = Instant.DISTANT_PAST

    // 鳴り始めた時刻。タイマーごとに 5 分を数える。アプリが動き直すと、音も止まっているので空でよい
    private val rangAt = mutableMapOf<Long, Instant>()

    // region 時間割

    /** 予定を保存する（F-018）。番号がなければ足し、あれば置き換える。 */
    suspend fun saveEntry(call: Call, entry: TimetableEntry): Receipt<Unit> = handle(call) {
        if (entry.days.isEmpty()) return@handle Receipt.Rejected("曜日がない")
        if (entry.start == entry.end) return@handle Receipt.Rejected("始まりと終わりが同じ")
        val entries = timetables.read().getOrThrow().entries
        if (entries.any { it.id != entry.id && it.copy(id = entry.id) == entry }) {
            return@handle Receipt.Rejected("同じ予定がある")
        }
        if (entry.id != null && entries.none { it.id == entry.id }) {
            return@handle Receipt.Rejected(NOT_FOUND)
        }
        timetables.saveEntry(entry).toReceipt()
    }

    /** 予定を消す（F-019）。 */
    suspend fun deleteEntry(call: Call, id: Long): Receipt<Unit> = handle(call) {
        if (timetables.read().getOrThrow().entries.none { it.id == id }) {
            return@handle Receipt.Rejected(NOT_FOUND)
        }
        timetables.deleteEntry(id).toReceipt()
    }

    /** 例外日を足す（F-020）。昨日始まった予定が続いている間は、昨日も選べる。 */
    suspend fun addException(call: Call, date: LocalDate): Receipt<Unit> = handle(call) {
        val now = clock.now()
        val yesterday = calculator.dateOf(now).minusDays(1)
        val timetable = timetables.read().getOrThrow()
        val passed = date < yesterday ||
            (date == yesterday && !calculator.startedOnAndRunning(timetable, date, now))
        when {
            date in timetable.exceptions -> Receipt.Rejected("もう例外日")
            passed -> Receipt.Rejected("過ぎた日")
            else -> timetables.addException(date, keepFrom = yesterday).toReceipt()
        }
    }

    /** 例外日を消す（F-021）。 */
    suspend fun removeException(call: Call, date: LocalDate): Receipt<Unit> = handle(call) {
        if (date !in timetables.read().getOrThrow().exceptions) {
            return@handle Receipt.Rejected("例外日ではない")
        }
        timetables.removeException(date).toReceipt()
    }

    // endregion

    // region タイマー

    /** タイマーをかける（F-022）。[label] は、なければ null。 */
    suspend fun startTimer(call: Call, length: Duration, label: String?): Receipt<Unit> =
        handle(call) {
            if (length < MIN_LENGTH) return@handle Receipt.Rejected("長さがおかしい")
            val before = readTimers().also(::settleSilence).filterNot { it.isSilenced() }
            if (!waker.canWakeExactly()) {
                state = state.copy(needsExactAlarm = true)
                publish()
                return@handle Receipt.Rejected("正確な時刻に鳴らす権限がない")
            }
            // 保存するとミリ秒になるので、はじめからそろえる
            val dueAt = Instant.fromEpochMilliseconds(
                (clock.now() + length).toEpochMilliseconds()
            )
            val name = label?.trim()?.take(LABEL_LENGTH)?.ifEmpty { null }
            var id: Long? = null
            try {
                id = stored { timers.add(name, dueAt) }.getOrThrow()
                waker.wakeTimerAt(id, dueAt).getOrThrow()
            } catch (e: Throwable) {
                // 「失敗した」と答えたタイマーが、後で鳴らないようにする
                withContext(NonCancellable) { discard(id, dueAt) }
                throw e
            }
            state = state.copy(
                timers = before.toTimers() + Timer(id, name, dueAt, ringing = false),
                needsExactAlarm = false
            )
            Receipt.Done(Unit)
        }

    // 時計が戻っても、これからかけるタイマーに前の印が効かないように、番号の印に移す
    private fun settleSilence(saved: List<SavedTimer>) {
        silenced += saved.filter { it.isSilenced() }.map { it.id }
        silencedUntil = Instant.DISTANT_PAST
    }

    private suspend fun discard(id: Long?, dueAt: Instant) {
        silencedDues += dueAt
        if (id == null) return
        waker.cancelTimer(id)
        withTimeoutOrNull(DISCARD_LIMIT) { timers.remove(listOf(id)) }
    }

    /**
     * タイマーを止める（F-023）。[id] が null なら、鳴っているものを全部止める。
     *
     * 音は、順番を待つ前に止める。
     */
    suspend fun stopTimer(call: Call, id: Long?): Receipt<Unit> {
        val pressedAt = clock.now()
        val known = state.timers.map { SavedTimer(it.id, it.label, it.dueAt) }
        val wasRinging = silence(id, pressedAt, known)
        return handle(call) {
            val saved = stored { timers.read() }.getOrElse {
                state = state.copy(timers = state.timers.filterNot { it.isSilenced() })
                publish()
                return@handle Receipt.Failed(it)
            }
            val targets = saved.filter { if (id == null) it.dueAt <= pressedAt else it.id == id }
            if (targets.isEmpty()) {
                // 音を止めた後、ここへ来る前に、F-024 が行を片付けていることがある
                if (wasRinging) {
                    state = state.copy(timers = state.timers.filterNot { it.isSilenced() })
                    return@handle Receipt.Done(Unit)
                }
                return@handle Receipt.Rejected(
                    if (id == null) "鳴っているタイマーがない" else "タイマーが見つからない"
                )
            }
            silence(id, pressedAt, saved)
            val removed = stored { timers.remove(targets.map { it.id }) }
            // 鳴っているものは、行を消せなくても、遅れて届く合図で鳴り直さないようにする
            targets.filter { removed.isSuccess || it.isSilenced() }
                .forEach { waker.cancelTimer(it.id) }
            val gone = if (removed.isSuccess) targets.map { it.id }.toSet() else emptySet()
            state = state.copy(
                timers = saved.filterNot { it.id in gone || it.isSilenced() }.toTimers()
            )
            publish()
            removed.toReceipt()
        }
    }

    /**
     * 止める相手が鳴っているものなら印を付け、ほかに鳴っているものがなければ音を止める。
     *
     * 相手は [pressedAt]（押した時刻）で決め、ほかに鳴っているものがあるかは今の時刻で決める。
     * 鳴っているものに印を付けたら true。
     */
    private fun silence(id: Long?, pressedAt: Instant, known: List<SavedTimer>): Boolean {
        val targets = known.filter { it.dueAt <= pressedAt && (id == null || it.id == id) }
        if (id != null && targets.isEmpty()) return false
        silenced += targets.map { it.id }
        if (id == null) silencedUntil = maxOf(silencedUntil, pressedAt)
        val now = clock.now()
        if (known.none { it.dueAt <= now && !it.isSilenced() }) ringer.stop()
        return targets.isNotEmpty()
    }

    /** タイマーを今の時刻に合わせる（F-024）。 */
    suspend fun syncTimers(call: Call): Receipt<Unit> = handle(call) {
        val (dead, live) = readTimers().partition { it.isSilenced() }
        // 読んでいる間に受信口が鳴らし始めることがあるので、音、時刻の順に、読んだ後で見る
        val ringing = ringer.state.value
        val now = clock.now()
        val (due, ahead) = live.partition { it.dueAt <= now }
        rangAt.keys.retainAll(live.map { it.id }.toSet())
        val (expired, ring) = due.partition { it.isOver(ringing, now) }
        val fresh = ring.filter { it.id !in rangAt }
        fresh.forEach { rangAt[it.id] = now }
        when {
            ringing && ring.isEmpty() -> ringer.stop()

            // もう鳴っていても、鳴らし直すと、音が自分で止まるまでの 5 分が延びる
            fresh.any { !it.isSilenced() } -> ringer.ring()
        }
        val exact = waker.canWakeExactly()
        val wakes = ahead.map { waker.wakeTimerAt(it.id, it.dueAt) }
        expired.forEach {
            silenced += it.id
            notifier.showMissed(it)
        }
        state = AlarmState(
            timers = (ring + ahead).toTimers(now),
            nextRingEnd = ring.mapNotNull { rangAt[it.id] }.minOrNull()?.plus(RING_LENGTH),
            needsExactAlarm = !exact && (ahead.isNotEmpty() || state.needsExactAlarm)
        )
        publish()
        val finished = (dead + expired).map { it.id }
        if (finished.isNotEmpty()) stored { timers.remove(finished) }.getOrThrow()
        wakes.forEach { it.getOrThrow() }
        Receipt.Done(Unit)
    }

    // 鳴り始めてから 5 分たったか。鳴らせないまま 5 分過ぎたものも、もう鳴らさない
    private fun SavedTimer.isOver(ringing: Boolean, now: Instant): Boolean {
        val start = rangAt[id] ?: return !ringing && now - dueAt >= RING_LENGTH
        return !ringing || now - start >= RING_LENGTH
    }

    private fun SavedTimer.isSilenced() =
        id in silenced || dueAt in silencedDues || dueAt <= silencedUntil

    private fun Timer.isSilenced() = SavedTimer(id, label, dueAt).isSilenced()

    private fun List<SavedTimer>.toTimers(now: Instant = clock.now()) =
        map { Timer(it.id, it.label, it.dueAt, ringing = it.dueAt <= now) }

    private suspend fun readTimers() = stored { timers.read() }.getOrThrow()

    private suspend fun <T> stored(action: suspend () -> Result<T>): Result<T> =
        withTimeoutOrNull(STORE_LIMIT) { action() }
            ?: Result.failure(IllegalStateException("端末の保存先が返らない"))

    // endregion

    private fun Result<Unit>.toReceipt(): Receipt<Unit> =
        fold({ Receipt.Done(Unit) }, { Receipt.Failed(it) })

    private companion object {
        const val NOT_FOUND = "予定が見つからない"
        const val LABEL_LENGTH = 20
        val MIN_LENGTH = 1.seconds

        /** 鳴らす長さ。[AlarmRinger] が自分で止まるまでと同じにする。 */
        val RING_LENGTH = 5.minutes
        val STORE_LIMIT = 2.seconds
        val DISCARD_LIMIT = 1.seconds

        /** 止める操作が抜けると困るので、10 秒まで待つ。続けて押しても、そのまま行う。 */
        object NoConflict : ConflictPolicy(waitTimeout = 10.seconds) {
            override fun check(call: Call, recent: List<Call>): Receipt<Nothing>? = null
        }
    }
}

/** アラームの機能の状態。 */
data class AlarmState(
    /** 動いているタイマー。鳴る時刻の早い順とは限らない。 */
    val timers: List<Timer> = emptyList(),
    /** 「アラームとリマインダー」の権限を付けてもらう案内が要る。 */
    val needsExactAlarm: Boolean = false,
    /** 鳴っているもののうち、いちばん早く鳴り終える時刻。この時刻に F-024 を押す。 */
    val nextRingEnd: Instant? = null
)

/** 動いているタイマー。[label] は、付けていなければ null。 */
data class Timer(val id: Long, val label: String?, val dueAt: Instant, val ringing: Boolean)
