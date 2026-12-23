package io.github.koyatofu.astr.entry

import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.ApiKeyCheck
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.settings.SetupProgress
import io.github.koyatofu.astr.data.usage.TokenCounts
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.data.usage.UsageRecord
import io.github.koyatofu.astr.feature.profile.ApiKeyStatus
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.feature.profile.SavedKeyState
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import io.github.koyatofu.astr.feature.quietmode.QuietState
import io.github.koyatofu.astr.remote.RemoteFixture
import java.time.YearMonth
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventWatcherTest {
    private val x = RemoteFixture()
    private val clock = x.clock
    private val settings = x.settings
    private val usage = x.usage
    private val feature = x.profile
    private val events = x.events
    private val user = x.user

    private suspend fun saveKey() {
        settings.update { it.copy(setup = it.setup.copy(consentedAt = clock.now())) }
        settings.saveApiKey("sk-ant-1234")
    }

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

    // region API キーの確認

    /**
     * 番号：TEST-CONV-77
     * 確かめること：アプリを開いたときに、保存してある API キーを確かめること。
     * 成功の条件：画面が出る前は確かめない。使えると分かった後は確かめず、確かめられなかった後は次に開いたときに確かめ直す。
     * キーがなければ何も出さない。確かめている間も、設定のほかのボタンは断られない。
     */
    @Test
    fun appOpened_checksSavedKey() = runTest {
        val watcher = x.watcher(backgroundScope)
        watcher.start()
        watcher.onScreen()
        runCurrent()
        assertEquals(SavedKeyState(), x.savedKey.state)

        saveKey()
        x.llm.result = ApiKeyCheck.Invalid(LlmFailure(FailureCause.NO_NETWORK, "切れている"))
        watcher.onScreen()
        runCurrent()
        assertEquals(
            SavedKeyState("1234", status = ApiKeyStatus.Unusable(FailureCause.NO_NETWORK)),
            x.savedKey.state
        )

        x.llm.result = ApiKeyCheck.Valid
        x.llm.delay = 3.seconds
        watcher.onScreen()
        runCurrent()
        assertTrue(x.savedKey.state.checking)
        assertEquals(Receipt.Done(Unit), user.setMonthlyBudget(600))
        advanceTimeBy(4.seconds)
        assertEquals(SavedKeyState("1234", status = ApiKeyStatus.Usable), x.savedKey.state)
        watcher.onScreen()
        runCurrent()
        assertEquals(2, x.llm.checkedKeys.size)
    }

    /**
     * 番号：TEST-CONV-77
     * 確かめること：同意するまで、API キーの確認でも、外に何も送らないこと。
     * 成功の条件：画面が出ても、直接頼まれても確かめない。同意したら、開き直さなくても確かめる。
     */
    @Test
    fun beforeConsent_doesNotCheckKey() = runTest {
        saveKey()
        val agreed = settings.settings.first().setup
        settings.update { it.copy(setup = SetupProgress()) }
        val watcher = x.watcher(backgroundScope)
        watcher.start()
        watcher.onScreen()
        runCurrent()
        assertTrue(events.checkApiKey() is Receipt.Rejected)
        assertTrue(x.llm.checkedKeys.isEmpty())

        settings.update { it.copy(setup = agreed) }
        runCurrent()
        assertEquals(ApiKeyStatus.Usable, x.savedKey.state.status)
    }

    /**
     * 番号：TEST-CONV-77
     * 確かめること：API キーの確認が返ってこないとき、10 秒で諦めること。
     * 成功の条件：確かめられなかったことになり、確認中のまま残らない。
     */
    @Test
    fun savedKeyCheck_tooSlow_givesUp() = runTest {
        saveKey()
        x.llm.delay = 1.minutes
        assertTrue(events.checkApiKey() is Receipt.Failed)
        val expected = ApiKeyStatus.Unusable(FailureCause.DEADLINE)
        assertEquals(SavedKeyState("1234", status = expected), x.savedKey.state)
    }

    // endregion

    // region 目安額の知らせ

    /**
     * 番号：TEST-CONV-63
     * 確かめること：使用量が目安額の 80% か 100% に届いたら、見張りが F-006 を押すこと。
     * 成功の条件：届く前は何も出ず、80% と 100% でそれぞれの知らせが出て、閉じた後は同じ月に出ない。
     */
    @Test
    fun usage_reachesLevels_showsNotices() = runTest {
        x.watcher(backgroundScope).start()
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
        x.watcher(backgroundScope).start()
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

    // region 聞かないモードを合わせる

    /**
     * 番号：TEST-QUIET-13
     * 確かめること：動き出したとき、時間割が変わったとき、時刻が来たとき、画面が前に出たときに合わせること。
     * 成功の条件：それぞれで F-017 が押され、何もない間は押されない。
     */
    @Test
    fun quietMode_isSyncedOnEachCause() = runTest {
        val watcher = x.watcher(backgroundScope)
        watcher.start()
        runCurrent()
        assertEquals(AstrMode.NORMAL, x.quiet.state.mode)
        val atStart = x.pressed("quiet.sync")

        advanceTimeBy(5.minutes)
        assertEquals(atStart, x.pressed("quiet.sync"))
        watcher.onScreen()
        runCurrent()
        assertEquals(atStart + 1, x.pressed("quiet.sync"))

        x.quietParts.addQuietTime("12:00", "13:00")
        runCurrent()
        assertEquals(atStart + 2, x.pressed("quiet.sync"))
        clock.now = at("12:00")
        advanceTimeBy(31.seconds)
        assertEquals(at("13:00"), x.quiet.state.quietEnd)
        clock.now = at("13:00")
        advanceTimeBy(31.seconds)
        assertEquals(QuietState(AstrMode.QUIET), x.quiet.state)
    }

    /**
     * 番号：TEST-QUIET-13
     * 確かめること：失敗したら押し直すこと。断られた解除は押し直さないこと。
     * 成功の条件：読めるようになると 30 秒ほどで通常になり、解除は 1 回しか押されない。
     */
    @Test
    fun quietMode_failedSyncIsRetried() = runTest {
        x.quietParts.saved.failReads = true
        x.watcher(backgroundScope).start()
        runCurrent()
        assertEquals(AstrMode.UNKNOWN, x.quiet.state.mode)
        x.quietParts.saved.failReads = false
        advanceTimeBy(31.seconds)
        assertEquals(AstrMode.NORMAL, x.quiet.state.mode)

        x.quietParts.addQuietTime("09:00", "10:00")
        runCurrent()
        x.events.releaseQuietMode()
        clock.now = at("10:00")
        advanceTimeBy(2.minutes)
        assertEquals(QuietState(AstrMode.QUIET), x.quiet.state)
        assertEquals(1, x.pressed("quiet.release"))
    }

    // endregion

    // region タイマーを合わせる

    /**
     * 番号：TEST-TIMER-14
     * 確かめること：動き出したときと、音が止まったときに合わせ、失敗したら押し直すこと。
     * 成功の条件：動き出すと残っていたタイマーを頼み直し、5 分鳴って止まったものは通知になって消える。
     */
    @Test
    fun timers_areSyncedOnStartAndRingEnd() = runTest {
        val timers = x.timerParts
        timers.saved.add("パスタ", at("09:03")).getOrThrow()
        timers.saved.failReads = true
        x.watcher(backgroundScope).start()
        runCurrent()
        assertTrue(x.alarms.state.timers.isEmpty())
        timers.saved.failReads = false
        advanceTimeBy(31.seconds)
        assertEquals(mapOf(1L to at("09:03")), x.quietParts.waker.timers.toMap())

        clock.now = at("09:03")
        timers.ringer.ring()
        x.events.syncTimers()
        assertTrue(x.alarms.state.timers.single().ringing)
        runCurrent()
        clock.now = at("09:08")
        timers.ringer.stop()
        runCurrent()
        assertTrue(x.alarms.state.timers.isEmpty())
        assertEquals(listOf(1L), timers.notifier.missed)
    }

    /**
     * 番号：TEST-TIMER-15
     * 確かめること：重なって鳴っている間でも、先の 1 件が鳴り終える時刻に合わせ直すこと。
     * 成功の条件：音が続いたまま、5 分たった 1 件だけが片付く。
     */
    @Test
    fun timers_areSyncedWhenOneRingEnds() = runTest {
        val timers = x.timerParts
        timers.saved.add("パスタ", at("09:01")).getOrThrow()
        timers.saved.add("お茶", at("09:04")).getOrThrow()
        x.watcher(backgroundScope).start()
        runCurrent()
        listOf("09:01", "09:04").forEach {
            clock.now = at(it)
            timers.ringer.ring()
            x.events.syncTimers()
            runCurrent()
        }
        clock.now = at("09:06")
        advanceTimeBy(5.minutes + 2.seconds)
        assertEquals(listOf("お茶"), x.alarms.state.timers.map { it.label })
        assertTrue(timers.ringer.state.value)
    }

    // endregion
}
