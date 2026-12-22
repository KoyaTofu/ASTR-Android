package io.github.koyatofu.astr.entry

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import io.github.koyatofu.astr.data.usage.FakeUsageRepository
import io.github.koyatofu.astr.data.usage.TokenCounts
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.data.usage.UsageRecord
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.remote.EventRemote
import io.github.koyatofu.astr.remote.UserRemote
import java.time.YearMonth
import java.time.ZoneId
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventWatcherTest {
    private val clock = FakeClock()
    private val settings = FakeSettingsRepository()
    private val usage = FakeUsageRepository()
    private val log = CallLog(capacity = 50)
    private val feature = TwinProfileFeature(settings, FakeLlmClient(), clock)
    private val meter = UsageMeter(usage, settings, clock, ZoneId.of("Asia/Tokyo"))
    private val events = EventRemote(feature, log, clock)
    private val user = UserRemote(feature, log, clock)

    /** 150 円/ドル、目安額 500 円の初期値で、[yen] 円分の使用量。 */
    private suspend fun spend(yen: Long) {
        usage.add(
            UsageRecord(
                clock.now(),
                UsagePurpose.CONVERSATION,
                "claude-haiku-5-5",
                TokenCounts(1, 1, 0, 0),
                yen * 1_000_000 / 150
            )
        )
    }

    // region 目安額の知らせ

    /**
     * 番号：TEST-CONV-63
     * 確かめること：使用量が目安額の 80% か 100% に届いたら、見張りが F-006 を押すこと。
     * 成功の条件：届く前は何も出ず、80% と 100% でそれぞれの知らせが出て、閉じた後は同じ月に出ない。
     */
    @Test
    fun usage_reachesLevels_showsNotices() = runTest {
        EventWatcher(events, backgroundScope, meter, settings).start()
        spend(399)
        runCurrent()
        assertNull(feature.state.budgetNotice)

        spend(2)
        runCurrent()
        assertEquals(BudgetNotice.NEAR, feature.state.budgetNotice)
        user.dismissBudgetNotice()
        spend(1)
        runCurrent()
        assertNull(feature.state.budgetNotice)

        spend(100)
        runCurrent()
        assertEquals(BudgetNotice.FULL, feature.state.budgetNotice)
    }

    /**
     * 番号：TEST-CONV-63
     * 確かめること：月が変わったら、新しい月の使用量で知らせ直すこと。
     * 成功の条件：次の月に 80% へ届くと、もう一度知らせが出る。
     */
    @Test
    fun newMonth_showsAgain() = runTest {
        EventWatcher(events, backgroundScope, meter, settings).start()
        spend(450)
        runCurrent()
        user.dismissBudgetNotice()

        clock.advance(31.days)
        advanceTimeBy(11.minutes)
        runCurrent()
        assertNull(feature.state.budgetNotice)
        spend(450)
        runCurrent()
        assertEquals(BudgetNotice.NEAR, feature.state.budgetNotice)
    }

    /**
     * 番号：TEST-CONV-24
     * 確かめること：目安額の 80% と 100% で、それぞれ月に 1 回だけ知らせが出ること。
     * 成功の条件：同じ月の 2 回目は断られ、一度に 100% を超えたら 80% は出ず、次の月はまた出る。
     */
    @Test
    fun showBudgetNotice_oncePerMonth() = runTest {
        val month = YearMonth.of(2027, 1)

        assertEquals(Receipt.Done(Unit), events.showBudgetNotice(month, 100))
        assertEquals(BudgetNotice.FULL, feature.state.budgetNotice)
        assertTrue(events.showBudgetNotice(month, 100) is Receipt.Rejected)
        assertTrue(events.showBudgetNotice(month, 80) is Receipt.Rejected)
        assertEquals(Receipt.Done(Unit), events.showBudgetNotice(month.plusMonths(1), 80))
        assertEquals(BudgetNotice.NEAR, feature.state.budgetNotice)
        assertTrue(events.showBudgetNotice(month, 50) is Receipt.Rejected)
    }

    /**
     * 番号：TEST-CONV-24
     * 確かめること：知らせた年月を保存できなければ、知らせないこと。
     * 成功の条件：受付票が「失敗した」になり、知らせは出ない。
     */
    @Test
    fun showBudgetNotice_storageFailure_showsNothing() = runTest {
        settings.failWrites = true

        assertTrue(events.showBudgetNotice(YearMonth.of(2027, 1), 80) is Receipt.Failed)
        assertNull(feature.state.budgetNotice)
    }

    // endregion
}
