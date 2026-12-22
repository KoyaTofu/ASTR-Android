package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import io.github.koyatofu.astr.core.ai.ApiKey
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock

/** ユーザーが押すリモコン。画面と、声を聞く常駐サービスが使う。 */
@Singleton
class UserRemote @Inject constructor(
    private val profile: TwinProfileFeature,
    log: CallLog,
    clock: Clock
) : Remote(Caller.User, log, clock) {
    suspend fun loadProfile(): Receipt<Unit> = press("profile.load") { profile.load(it) }

    /** API キーは呼び出しの記録に残さないため、入力として渡さない。 */
    suspend fun saveApiKey(apiKey: ApiKey): Receipt<Unit> =
        press("profile.save_api_key") { profile.saveApiKey(it, apiKey) }

    suspend fun clearApiKey(): Receipt<Unit> =
        press("profile.clear_api_key") { profile.clearApiKey(it) }

    suspend fun setMonthlyBudget(yen: Int): Receipt<Unit> =
        press("profile.set_monthly_budget", yen) { profile.setMonthlyBudget(it, yen) }

    suspend fun setUsdJpyRate(rate: Int): Receipt<Unit> =
        press("profile.set_usd_jpy_rate", rate) { profile.setUsdJpyRate(it, rate) }

    suspend fun dismissBudgetNotice(): Receipt<Unit> =
        press("profile.dismiss_budget_notice") { profile.dismissBudgetNotice(it) }
}
