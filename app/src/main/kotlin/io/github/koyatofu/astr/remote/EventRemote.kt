package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock

/** 時刻や端末の出来事が押すリモコン。見張りと受信口が使う。AI やネットがなくても動く。 */
@Singleton
class EventRemote @Inject constructor(
    private val profile: TwinProfileFeature,
    log: CallLog,
    clock: Clock
) : Remote(Caller.Event, log, clock) {
    suspend fun showBudgetNotice(month: YearMonth, percent: Int): Receipt<Unit> =
        press("profile.show_budget_notice", "$month $percent%") {
            profile.showBudgetNotice(it, month, percent)
        }
}
