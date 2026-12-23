package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import io.github.koyatofu.astr.feature.alarm.AlarmFeature
import io.github.koyatofu.astr.feature.profile.SavedKeyFeature
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.feature.quietmode.QuietModeFeature
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock

/** 時刻や端末の出来事が押すリモコン。見張りと受信口が使う。AI やネットがなくても動く。 */
@Singleton
class EventRemote @Inject constructor(
    private val profile: TwinProfileFeature,
    private val quiet: QuietModeFeature,
    private val alarms: AlarmFeature,
    private val savedKey: SavedKeyFeature,
    log: CallLog,
    clock: Clock
) : Remote(Caller.Event, log, clock) {
    suspend fun showBudgetNotice(month: YearMonth, percent: Int): Receipt<Unit> =
        press("profile.show_budget_notice", "$month $percent%") {
            profile.showBudgetNotice(it, month, percent)
        }

    /** 保存してある API キーが、今も使えるかを確かめる。 */
    suspend fun checkApiKey(): Receipt<Unit> = press("profile.check_api_key") { savedKey.check(it) }

    /** [timetableEdited] は、時間割を直した直後のとき。 */
    suspend fun syncQuietMode(timetableEdited: Boolean = false): Receipt<Unit> =
        press("quiet.sync", timetableEdited) { quiet.sync(it, timetableEdited) }

    suspend fun syncTimers(): Receipt<Unit> = press("timer.sync") { alarms.syncTimers(it) }

    /** 通知の「止める」が押されたとき。鳴っているものだけを止める。 */
    suspend fun stopTimer(): Receipt<Unit> = press("timer.stop") { alarms.stopTimer(it, id = null) }

    /** 通知の「解除」が押されたとき。確認を出せないので、時間割の聞かない時間の中では解除しない。 */
    suspend fun releaseQuietMode(): Receipt<Unit> =
        press("quiet.release") { quiet.release(it, confirmed = false) }
}
