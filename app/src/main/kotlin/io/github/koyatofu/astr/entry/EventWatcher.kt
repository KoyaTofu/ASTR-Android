package io.github.koyatofu.astr.entry

import android.util.Log
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.caller.StateWatcher
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.alarm.AlarmRinger
import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.usage.MonthlyUsage
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.timetable.TimetableRepository
import io.github.koyatofu.astr.feature.alarm.AlarmFeature
import io.github.koyatofu.astr.feature.profile.ApiKeyStatus
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.feature.profile.SavedKeyFeature
import io.github.koyatofu.astr.feature.quietmode.QuietModeFeature
import io.github.koyatofu.astr.remote.EventRemote
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update

/** 状態の変化を見て、機能を連動させる見張り。 */
@Singleton
class EventWatcher @Inject constructor(
    remote: EventRemote,
    @ApplicationScope scope: CoroutineScope,
    private val usage: UsageMeter,
    private val settings: SettingsRepository,
    private val timetables: TimetableRepository,
    private val quiet: QuietModeFeature,
    private val alarms: AlarmFeature,
    private val savedKey: SavedKeyFeature,
    private val mode: ModeController,
    private val ringer: AlarmRinger,
    private val clock: Clock
) : StateWatcher<EventRemote>(remote, scope, { Log.w("EventWatcher", "見張りの中で失敗した", it) }) {

    // 画面が前に出た回数。眠っている間に過ぎた時刻を、すぐ取り戻すために見る
    private val screens = MutableStateFlow(0)

    override fun start() {
        watchBudget()
        watchQuietMode()
        watchTimers()
        watchApiKey()
    }

    /** 画面が前に出るたびに呼ぶ。 */
    fun onScreen() = screens.update { it + 1 }

    // 画面が前に出たときと、同意したときに、API キーを確かめる。使えると分かった後は、アプリを開き直すまで確かめない
    private fun watchApiKey() {
        val agreed = settings.settings.map { it.setup.consentedAt != null }.distinctUntilChanged()
        watch(combine(screens, agreed, ::Pair)) { (shown, consented) ->
            val wanted = shown > 0 && consented
            if (wanted && savedKey.state.status != ApiKeyStatus.Usable) remote.checkApiKey()
        }
    }

    // 動き出したとき、画面が前に出たとき、見直す時刻が来たとき、時間割が変わったときに合わせ直す
    private fun watchQuietMode() {
        watch(screens) { syncQuietMode(timetableEdited = false) }
        watch(timetables.timetable) { syncQuietMode(timetableEdited = true) }
        val due = flow {
            while (true) {
                // 直らない間は、見るたびに押せるように、違う値を流す
                emit(if (quietCheckDue()) clock.now() else null)
                delay(CLOCK_CHECK)
            }
        }
        watch(due) { if (it != null) syncQuietMode(timetableEdited = false) }
    }

    // 動き出したとき、画面が前に出たとき、音が止まったとき、どれかが 5 分鳴り終えたときに合わせ直す。
    // うまくいくまで 30 秒ごとに押し直す
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun watchTimers() {
        watch(screens) { syncTimers() }
        watch(ringer.state.drop(1)) { ringing -> if (!ringing) syncTimers() }
        val ringEnd = alarms.changes.map { it.state.nextRingEnd }.distinctUntilChanged()
            .transformLatest { end ->
                if (end == null) return@transformLatest
                // 少しでも早く起きると、まだ鳴り終えていないことになるので、1 秒過ぎてから見る
                delay(end - clock.now() + RING_END_SLACK)
                emit(end)
            }
        watch(ringEnd) { syncTimers() }
    }

    private suspend fun syncTimers() {
        while (remote.syncTimers() !is Receipt.Done) delay(CLOCK_CHECK)
    }

    private fun quietCheckDue(): Boolean {
        val now = clock.now()
        val state = quiet.state
        return mode.quietTimeStarted() ||
            listOfNotNull(state.until, state.quietEnd).any { it <= now }
    }

    // 断られたか失敗したら、うまくいくまで 30 秒ごとに押し直す
    private suspend fun syncQuietMode(timetableEdited: Boolean) {
        while (remote.syncQuietMode(timetableEdited) !is Receipt.Done) delay(CLOCK_CHECK)
    }

    // 今月の費用が目安額の 80% か 100% に届いたら知らせる。断られたら、次に使用量が変わったときに押し直す
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun watchBudget() {
        val month = flow {
            while (true) {
                emit(usage.currentMonth())
                delay(MONTH_CHECK)
            }
        }.distinctUntilChanged()
        val reached = combine(
            month.flatMapLatest(usage::observeMonth),
            settings.settings
        ) { used, saved ->
            val level = used.reachedLevel()?.takeIf { it.shownIn(saved) != used.month }
            Triple(used.month, level, used.calls)
        }
        watch(reached) { (month, level, _) ->
            if (level != null) remote.showBudgetNotice(month, level.percent)
        }
    }

    private fun MonthlyUsage.reachedLevel(): BudgetNotice? = BudgetNotice.entries
        .lastOrNull { budgetYen > 0 && yen * PERCENT >= budgetYen.toLong() * it.percent }

    private companion object {
        const val PERCENT = 100
        val MONTH_CHECK = 10.minutes
        val CLOCK_CHECK = 30.seconds
        val RING_END_SLACK = 1.seconds
    }
}
