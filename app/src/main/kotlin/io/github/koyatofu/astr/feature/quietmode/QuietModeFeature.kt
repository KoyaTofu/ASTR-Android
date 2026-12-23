package io.github.koyatofu.astr.feature.quietmode

import io.github.koyatofu.astr.arch.feature.ConflictPolicy
import io.github.koyatofu.astr.arch.feature.Draft
import io.github.koyatofu.astr.arch.feature.Feature
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.notify.QuietNotifier
import io.github.koyatofu.astr.core.time.TimetableCalculator
import io.github.koyatofu.astr.core.time.WakeScheduler
import io.github.koyatofu.astr.data.quiet.QuietStatus
import io.github.koyatofu.astr.data.quiet.QuietStatusRepository
import io.github.koyatofu.astr.data.timetable.Timetable
import io.github.koyatofu.astr.data.timetable.TimetableRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 聞かないモードの機能（F-015〜F-017）。
 *
 * マイクを閉じるときは読み書きより先に、開けるときは保存の後に、モードを変える。
 * モードが分かっている間は [status] を正とし、分からないときだけ保存した状態を読む。
 */
@Singleton
class QuietModeFeature @Inject constructor(
    private val saved: QuietStatusRepository,
    private val timetables: TimetableRepository,
    private val calculator: TimetableCalculator,
    private val mode: ModeController,
    private val waker: WakeScheduler,
    private val notifier: QuietNotifier,
    private val clock: Clock
) : Feature<QuietState>(QuietState(), clock, NoConflict) {
    // 今の状態。モードが分からない間は null。保存に失敗しても、こちらを正とする
    private var status: QuietStatus? = null

    /** 聞かないモードを始める（F-015）。[until] が null なら、解除するまで。 */
    suspend fun start(call: Call, until: Instant?): Receipt<Unit> = handle(call) {
        val now = clock.now()
        if (until != null && until <= now) {
            return@handle Receipt.Rejected("終わる時刻が過ぎている")
        }
        mode.set(AstrMode.QUIET)
        // ここからは、押した画面が閉じられても最後まで行う。どの待ちにも締め切りがある
        withContext(NonCancellable) { startNow(until, now) }
    }

    private suspend fun Draft<QuietState>.startNow(until: Instant?, now: Instant): Receipt<Unit> {
        val (before, timetable) = read()
        // 読めないときと、時間割の聞かない時間に関わるときは、自動で終わらせない
        val untilReleased = before.isFailure || timetable == null ||
            calculator.quietEndAt(timetable, now) != null ||
            missedStart(before.getOrNull(), timetable, now)
        // もう聞かないモード中でも、後から言われた時刻で上書きする。延ばすのも早めるのも同じ
        val end = if (untilReleased) null else until
        return apply(QuietStatus(on = true, until = end, syncedAt = now), timetable)
    }

    /**
     * 聞かないモードを解除する（F-016）。
     *
     * 時間割の聞かない時間の中なら、[confirmed] のときだけ解除する。次の聞かない時間からは、また始まる。
     */
    suspend fun release(call: Call, confirmed: Boolean): Receipt<Unit> = handle(call) {
        if (mode.current() == AstrMode.NORMAL) {
            return@handle Receipt.Rejected("聞かないモードでない")
        }
        val now = clock.now()
        val timetable = readTimetable()
            ?: return@handle Receipt.Failed(IllegalStateException("時間割が読めない"))
        val quietEnd = calculator.quietEndAt(timetable, now)
        if (quietEnd != null && !confirmed) {
            return@handle Receipt.NeedsConfirmation("時間割の聞かない時間の中")
        }
        apply(
            QuietStatus(on = false, until = null, syncedAt = now, releasedUntil = quietEnd),
            timetable
        )
    }

    /** 今の時刻に合わせる（F-017）。[timetableEdited] なら、過ぎた時間の分は取り戻さない。 */
    suspend fun sync(call: Call, timetableEdited: Boolean): Receipt<Unit> = handle(call) {
        val now = clock.now()
        val (before, timetable) = read()
        if (before.isFailure || timetable == null) {
            // 保存に失敗したままの状態を忘れると、古い「通常」に戻ってしまうので、status は残す
            mode.set(AstrMode.UNKNOWN)
            state = QuietState(mode = AstrMode.UNKNOWN)
            publish()
            return@handle Receipt.Failed(IllegalStateException("聞かないモードか時間割が読めない"))
        }
        val last = before.getOrNull()
        val lookBack = !timetableEdited || state.mode == AstrMode.UNKNOWN
        val released = last?.releasedUntil?.takeIf { !last.on && it > now && !last.isAhead(now) }
        val quietTime = (released == null && calculator.quietEndAt(timetable, now) != null) ||
            (lookBack && missedStart(last, timetable, now))
        val next = when {
            quietTime -> QuietStatus(on = true, until = null, syncedAt = now)

            last != null && last.on && (last.until == null || last.until > now) ->
                last.copy(syncedAt = now)

            else ->
                QuietStatus(on = false, until = null, syncedAt = now, releasedUntil = released)
        }
        apply(next, timetable)
    }

    /** [next] にする。閉じるほうは保存に失敗しても閉じ、開けるほうは保存できなければ開けない。 */
    private suspend fun Draft<QuietState>.apply(
        next: QuietStatus,
        timetable: Timetable?
    ): Receipt<Unit> {
        val now = next.syncedAt
        val quietEnd = timetable?.let { calculator.quietEndAt(it, now) }
        val nextStart = timetable?.let { nextStart(it, now, next.releasedUntil) }
        // もう通常だったなら、保存に失敗しても通常のままにする
        val alreadyNormal = state.mode == AstrMode.NORMAL
        if (next.on) show(next, quietEnd, nextStart)
        val written = withTimeoutOrNull(STORE_LIMIT) { saveWithRetry(next) }
            ?: Result.failure(IllegalStateException("端末の保存先が返らない"))
        if (!next.on && (written.isSuccess || alreadyNormal)) {
            status = next
            mode.set(AstrMode.NORMAL, quietFrom = nextStart)
            state = QuietState(mode = AstrMode.NORMAL)
            publish()
            notifier.hide()
        }
        if (!next.on && written.isFailure) keepQuiet()
        waker.wakeQuietAt(state.nextCheck(nextStart))
        return written.fold({ Receipt.Done(Unit) }, { Receipt.Failed(it) })
    }

    // 一度の失敗では、利用者にやり直しを頼まない
    private suspend fun saveWithRetry(next: QuietStatus): Result<Unit> {
        var written = saved.save(next)
        repeat(SAVE_RETRIES) {
            if (written.isSuccess) return written
            delay(RETRY_GAP)
            written = saved.save(next)
        }
        return written
    }

    // 途中で解除した聞かない時間は飛ばす。その後に続く予定が足されていれば、終わりの時刻から始まる
    private fun nextStart(timetable: Timetable, now: Instant, releasedUntil: Instant?): Instant? =
        when {
            releasedUntil == null -> calculator.nextQuietStart(timetable, now)
            calculator.quietEndAt(timetable, releasedUntil) != null -> releasedUntil
            else -> calculator.nextQuietStart(timetable, releasedUntil)
        }

    // 待ちきれなかった「通常」が後から書かれても、次に動き出したときに解けないように、今の状態で上書きする
    private suspend fun keepQuiet() {
        val current = status?.takeIf { it.on } ?: return
        withTimeoutOrNull(KEEP_LIMIT) { saved.save(current) }
    }

    private fun Draft<QuietState>.show(next: QuietStatus, quietEnd: Instant?, nextStart: Instant?) {
        status = next
        mode.set(AstrMode.QUIET, quietFrom = nextStart)
        state = QuietState(AstrMode.QUIET, next.until, quietEnd)
        publish()
        notifier.show(quietEnd ?: next.until, releasable = quietEnd == null)
    }

    private fun QuietState.nextCheck(nextStart: Instant?): Instant? =
        listOfNotNull(nextStart, quietEnd, until).minOrNull()

    private fun missedStart(last: QuietStatus?, timetable: Timetable, now: Instant) =
        last != null && calculator.quietStartedBetween(
            timetable,
            // 途中で解除した聞かない時間は、見逃したものに数えない
            maxOf(
                last.syncedAt,
                last.releasedUntil?.takeIf {
                    !last.isAhead(now)
                } ?: last.syncedAt
            ),
            now
        )

    // 時計が戻された。前の日に解除した印が、別の聞かない時間に効かないようにする
    private fun QuietStatus.isAhead(now: Instant) = now < syncedAt - CLOCK_SLACK

    /** 今の状態と時間割。両方を同時に読み、合わせて [STORE_LIMIT] までしか待たない。 */
    private suspend fun read(): Pair<Result<QuietStatus?>, Timetable?> = coroutineScope {
        val timetable = async { readTimetable() }
        val before = status?.let { Result.success(it) } ?: readStatus()
        before to timetable.await()
    }

    private suspend fun readStatus(): Result<QuietStatus?> =
        withTimeoutOrNull(STORE_LIMIT) { saved.read() }
            ?: Result.failure(IllegalStateException("端末の保存先が返らない"))

    private suspend fun readTimetable(): Timetable? = withTimeoutOrNull(STORE_LIMIT) {
        timetables.timetable.map<Timetable, Timetable?> { it }.catch { emit(null) }.first()
    }

    private companion object {
        /** 読むのと書くのを合わせて、機能の 5 秒に収まるようにする。 */
        val STORE_LIMIT = 2.seconds
        val KEEP_LIMIT = 500.milliseconds
        const val SAVE_RETRIES = 2
        val RETRY_GAP = 200.milliseconds

        /** 時計の細かい合わせ直しは、戻されたとみなさない。 */
        val CLOCK_SLACK = 1.minutes

        /** 断られるとマイクが開いたままになるので、10 秒まで待つ。言い直しは、そのまま行う。 */
        object NoConflict : ConflictPolicy(waitTimeout = 10.seconds) {
            override fun check(call: Call, recent: List<Call>): Receipt<Nothing>? = null
        }
    }
}

/** 聞かないモードの状態。 */
data class QuietState(
    val mode: AstrMode = AstrMode.UNKNOWN,
    /** 終わる時刻。聞かないモード中に null なら、解除するまで。 */
    val until: Instant? = null,
    /** 時間割の聞かない時間の中なら、その終わり。この間の解除には確認が要る。 */
    val quietEnd: Instant? = null
)
