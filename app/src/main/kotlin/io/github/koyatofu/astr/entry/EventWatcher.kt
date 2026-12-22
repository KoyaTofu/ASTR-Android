package io.github.koyatofu.astr.entry

import android.util.Log
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.caller.StateWatcher
import io.github.koyatofu.astr.core.usage.MonthlyUsage
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.remote.EventRemote
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

/** 状態の変化を見て、機能を連動させる見張り。 */
@Singleton
class EventWatcher @Inject constructor(
    remote: EventRemote,
    @ApplicationScope scope: CoroutineScope,
    private val usage: UsageMeter,
    private val settings: SettingsRepository
) : StateWatcher<EventRemote>(remote, scope, { Log.w("EventWatcher", "見張りの中で失敗した", it) }) {

    override fun start() {
        watchBudget()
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
    }
}
