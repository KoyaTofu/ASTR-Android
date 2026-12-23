package io.github.koyatofu.astr.feature.alarm

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TimerTest {
    private val f = TimerFixture(FakeClock(at("09:00")))
    private val state get() = f.feature.state
    private val ids get() = state.timers.map { it.id }
    private val ringingIds get() = state.timers.filter { it.ringing }.map { it.id }

    private fun call(caller: Caller = Caller.Ai) = Call(caller, "test", null, f.clock.now(), null)

    private suspend fun start(length: Duration, label: String? = null) =
        f.feature.startTimer(call(), length, label)

    private suspend fun stop(id: Long? = null) = f.feature.stopTimer(call(Caller.User), id)

    private suspend fun sync() = f.feature.syncTimers(call(Caller.Event))

    /** 時刻が来て、受信口が先に鳴らしたことにする。 */
    private fun due(time: String) {
        f.clock.now = at(time)
        f.ringer.ring()
    }

    private fun assertDone(receipt: Receipt<*>) = assertTrue("$receipt", receipt is Receipt.Done)

    private fun assertFailed(receipt: Receipt<*>) =
        assertTrue("$receipt", receipt is Receipt.Failed)

    // region かける

    /**
     * 番号：TEST-TIMER-01
     * 確かめること：かけると保存され、その時刻に起こすよう頼むこと。
     * 成功の条件：名前は 20 字までになり、空白だけなら名前なしになる。
     */
    @Test
    fun start_savesAndSchedules() = runTest {
        assertDone(start(3.minutes, "あ".repeat(21)))
        assertDone(start(5.minutes, " "))
        assertEquals(
            listOf(
                Timer(1, "あ".repeat(20), at("09:03"), ringing = false),
                Timer(2, null, at("09:05"), ringing = false)
            ),
            state.timers
        )
        assertEquals(mapOf(1L to at("09:03"), 2L to at("09:05")), f.waker.timers.toMap())
        assertEquals(2, f.saved.rows.size)
    }

    /**
     * 番号：TEST-TIMER-01
     * 確かめること：1 秒より短い長さだけを断り、数と長さに上限がないこと。
     * 成功の条件：1 秒も 100 時間も受け、20 個でも全部動く。
     */
    @Test
    fun start_hasNoUpperLimit() = runTest {
        assertEquals(Receipt.Rejected("長さがおかしい"), start(999.milliseconds))
        assertDone(start(1.seconds))
        assertDone(start(100.hours))
        repeat(18) { assertDone(start(1.minutes)) }
        assertEquals(20, state.timers.size)
        assertEquals(20, f.waker.timers.size)
    }

    /**
     * 番号：TEST-TIMER-02
     * 確かめること：正確な時刻の権限がなければ断って案内を出し、付いてからかけると消えること。
     * 成功の条件：断っている間は何も保存せず、合わせ直しても、権限が付くまで案内は残る。
     */
    @Test
    fun start_withoutPermission_showsGuide() = runTest {
        f.waker.exact = false
        assertEquals(Receipt.Rejected("正確な時刻に鳴らす権限がない"), start(1.minutes))
        assertEquals(AlarmState(needsExactAlarm = true), state)
        assertTrue(f.saved.rows.isEmpty())
        sync()
        assertTrue(state.needsExactAlarm)

        f.waker.exact = true
        assertDone(start(1.minutes))
        assertFalse(state.needsExactAlarm)

        f.waker.exact = false
        assertDone(sync())
        assertTrue(state.needsExactAlarm)
        assertEquals(1, f.waker.timers.size)
    }

    /**
     * 番号：TEST-TIMER-12
     * 確かめること：かけるのに失敗したタイマーが、後で鳴らないこと。
     * 成功の条件：保存できない、頼めない、返事が遅い、片付けもできない、のどれでも、合わせ直して鳴らない。
     */
    @Test
    fun start_failure_neverRingsLater() = runTest {
        f.saved.failAdds = true
        assertFailed(start(1.minutes))
        f.saved.failAdds = false
        f.waker.failTimers = true
        assertFailed(start(1.minutes))
        assertTrue(f.saved.rows.isEmpty())
        f.saved.failRemoves = true
        assertFailed(start(1.minutes))
        f.waker.failTimers = false
        f.saved.addDelay = 3.seconds
        assertFailed(start(1.minutes))
        assertEquals(2, f.saved.rows.size)
        assertTrue(state.timers.isEmpty())

        f.saved.failRemoves = false
        f.clock.now = at("09:01")
        assertDone(sync())
        assertEquals(0, f.ringer.rings)
        assertTrue(f.saved.rows.isEmpty())
        assertTrue(f.notifier.missed.isEmpty())
    }

    // endregion

    // region 止める

    /**
     * 番号：TEST-TIMER-03
     * 確かめること：1 件だけ止める、鳴っているものだけ止める、がそれぞれできること。
     * 成功の条件：動いているものは残り、ないものは断る。
     */
    @Test
    fun stop_oneOrRinging() = runTest {
        start(1.minutes)
        start(2.minutes)
        start(3.minutes)
        assertEquals(Receipt.Rejected("鳴っているタイマーがない"), stop())
        assertEquals(Receipt.Rejected("タイマーが見つからない"), stop(9))
        assertDone(stop(2))
        assertEquals(listOf(1L, 3L), ids)
        assertEquals(setOf(1L, 3L), f.waker.timers.keys)

        due("09:01")
        sync()
        assertEquals(listOf(1L), ringingIds)
        assertDone(stop())
        assertEquals(listOf(3L), ids)
        assertFalse(f.ringer.state.value)
    }

    /**
     * 番号：TEST-TIMER-04
     * 確かめること：消せないときも、前の仕事が終わらないときも、音は止まること。
     * 成功の条件：受付票は失敗や断りでも、音はすぐ止まっている。
     */
    @Test
    fun stop_failureOrBusy_silences() = runTest {
        start(1.minutes)
        due("09:01")
        sync()
        f.saved.failRemoves = true
        assertFailed(stop(1))
        assertFalse(f.ringer.state.value)
        assertTrue(state.timers.isEmpty())
        f.saved.failRemoves = false
        sync()

        start(1.minutes)
        due("09:02")
        sync()
        f.saved.readDelay = 1.9.seconds
        val busy = List(8) { async { sync() } }
        runCurrent()
        val stopping = async { stop(2) }
        runCurrent()
        assertFalse(f.ringer.state.value)
        advanceTimeBy(10.seconds)
        runCurrent()
        assertEquals(Receipt.Rejected("実行中"), stopping.await())
        busy.forEach { it.await() }
        f.saved.readDelay = 0.seconds
        sync()
        assertFalse(f.ringer.state.value)
    }

    /**
     * 番号：TEST-TIMER-11
     * 確かめること：止めた音が、後の合わせ直しで鳴り直さないこと。
     * 成功の条件：消せなかった後も、鳴り始めた直後に止めた後も、鳴らず、行は次に消える。
     */
    @Test
    fun stoppedTimer_neverRingsAgain() = runTest {
        start(1.minutes)
        due("09:01")
        // まだ F-024 が動いていない
        f.saved.failRemoves = true
        assertFailed(stop())
        assertFailed(sync())
        assertFalse(f.ringer.state.value)
        f.saved.failRemoves = false
        assertDone(sync())
        assertFalse(f.ringer.state.value)
        assertEquals(1, f.ringer.rings)
        assertTrue(f.saved.rows.isEmpty())
        assertTrue(f.notifier.missed.isEmpty())
    }

    // endregion

    // region 合わせる

    /**
     * 番号：TEST-TIMER-05
     * 確かめること：時刻が来ると鳴っていることになり、鳴り終えると消えて通知が残ること。
     * 成功の条件：まだのものは頼み直し、鳴っていないものは鳴らし、5 分過ぎたものは鳴らさない。
     */
    @Test
    fun sync_ringsThenCleansUp() = runTest {
        start(3.minutes)
        f.waker.timers.clear()
        f.restart()
        assertDone(sync())
        assertEquals(setOf(1L), f.waker.timers.keys)

        // 電源が切れていて、2 分遅れて動き出した
        f.clock.now = at("09:05")
        assertDone(sync())
        assertEquals(1, f.ringer.rings)
        assertEquals(listOf(1L), ringingIds)

        // 遅れて鳴り始めたので、鳴る時刻から 5 分たっても続ける
        f.clock.now = at("09:09")
        assertDone(sync())
        assertTrue(f.ringer.state.value)
        f.ringer.stop()
        assertDone(sync())
        assertTrue(state.timers.isEmpty())
        assertEquals(listOf(1L), f.notifier.missed)
        assertEquals(1, f.ringer.rings)
    }

    /**
     * 番号：TEST-TIMER-05
     * 確かめること：読めないときと、消せないとき。
     * 成功の条件：どちらも「失敗した」になり、読めないときは鳴っている音を止めず、消せなくても通知は 1 回だけ出る。
     */
    @Test
    fun sync_storageFailure() = runTest {
        start(1.minutes)
        due("09:01")
        f.saved.failReads = true
        assertFailed(sync())
        assertTrue(f.ringer.state.value)

        f.saved.failReads = false
        f.saved.failRemoves = true
        f.ringer.stop()
        f.clock.now = at("09:06")
        assertFailed(sync())
        assertTrue(state.timers.isEmpty())
        assertFailed(sync())
        assertEquals(listOf(1L), f.notifier.missed)
        assertFalse(f.ringer.state.value)
    }

    /**
     * 番号：TEST-TIMER-13
     * 確かめること：複数のタイマーで、1 件だけ止めると音が続き、過ぎたものだけが片付くこと。
     * 成功の条件：2 件目を止めると音も止まる。時刻が来たものがないのに鳴っていれば止める。
     */
    @Test
    fun multipleTimers() = runTest {
        start(1.minutes)
        start(2.minutes)
        due("09:02")
        sync()
        assertEquals(listOf(1L, 2L), ringingIds)
        assertDone(stop(1))
        assertTrue(f.ringer.state.value)
        assertDone(stop(2))
        assertFalse(f.ringer.state.value)

        start(1.minutes)
        start(5.minutes)
        f.clock.now = at("09:09")
        assertDone(sync())
        assertEquals(listOf(3L), f.notifier.missed)
        assertEquals(listOf(4L), ringingIds)
        assertTrue(f.ringer.state.value)
        stop()

        f.ringer.ring()
        assertDone(sync())
        assertFalse(f.ringer.state.value)
    }

    /**
     * 番号：TEST-TIMER-13
     * 確かめること：鳴っているものを止める操作が、相手だけに効くこと。
     * 成功の条件：2 件鳴っていれば番号なしで両方消え、まだのものをやめても、鳴っている音は続く。
     */
    @Test
    fun stop_affectsOnlyTargets() = runTest {
        start(1.minutes)
        start(2.minutes)
        start(5.minutes)
        due("09:02")
        sync()
        assertDone(stop(3))
        assertTrue(f.ringer.state.value)
        assertEquals(listOf(1L, 2L), ids)
        assertDone(stop())
        assertTrue(state.timers.isEmpty())
        assertFalse(f.ringer.state.value)
    }

    /**
     * 番号：TEST-TIMER-15
     * 確かめること：重なって鳴ったとき、それぞれが鳴り始めてから 5 分で止まること。
     * 成功の条件：3 分ずらした 2 件で、先の 1 件だけが先に片付いて通知になり、音は後の 1 件が終わるまで続く。
     */
    @Test
    fun overlapping_eachRingsFiveMinutes() = runTest {
        start(1.minutes)
        start(4.minutes)
        due("09:01")
        sync()
        assertEquals(at("09:06"), state.nextRingEnd)
        due("09:04")
        sync()
        assertEquals(listOf(1L, 2L), ringingIds)

        f.clock.now = at("09:06")
        assertDone(sync())
        assertEquals(listOf(2L), ringingIds)
        assertEquals(listOf(1L), f.notifier.missed)
        assertTrue(f.ringer.state.value)
        assertEquals(at("09:09"), state.nextRingEnd)

        f.clock.now = at("09:09")
        assertDone(sync())
        assertTrue(state.timers.isEmpty())
        assertEquals(listOf(1L, 2L), f.notifier.missed)
        assertFalse(f.ringer.state.value)
        assertNull(state.nextRingEnd)
    }

    // endregion

    // region 重なったとき

    /**
     * 番号：TEST-TIMER-11
     * 確かめること：止めた印が、時計を戻した後にかけたタイマーに効かないこと。
     * 成功の条件：前より早い時刻に鳴るタイマーも残り、時刻が来ると鳴る。
     */
    @Test
    fun clockSetBack_newTimerStillRings() = runTest {
        stop()
        f.clock.now = at("08:00")
        assertDone(start(3.minutes))
        due("08:03")
        assertDone(sync())
        assertEquals(listOf(1L), ringingIds)
        assertTrue(f.ringer.state.value)
    }

    /**
     * 番号：TEST-TIMER-03
     * 確かめること：止めた直後に、合わせ直しが先に行を片付けても、止められたと答えること。
     * 成功の条件：受付票が「実行した」になる。
     */
    @Test
    fun stop_rowAlreadyCleaned_isDone() = runTest {
        start(1.minutes)
        due("09:01")
        sync()
        f.saved.readDelay = 1.seconds
        val syncing = async { sync() }
        runCurrent()
        val stopping = async { stop(1) }
        runCurrent()
        f.saved.rows = emptyList()
        syncing.await()
        assertDone(stopping.await())
        assertTrue(state.timers.isEmpty())
    }

    /**
     * 番号：TEST-TIMER-13
     * 確かめること：読んでいる間に鳴り始めた別のタイマーの音を、止めないこと。
     * 成功の条件：合わせている間でも、1 件目を止めている間でも、2 件目の音が続く。
     */
    @Test
    fun ringStartedWhileReading_isKept() = runTest {
        start(1.minutes)
        start(2.minutes)
        f.saved.readDelay = 1.seconds
        val syncing = async { sync() }
        runCurrent()
        due("09:01")
        assertDone(syncing.await())
        assertTrue(f.ringer.state.value)
        assertEquals(listOf(1L), ringingIds)

        val stopping = async { stop(1) }
        runCurrent()
        due("09:02")
        assertDone(stopping.await())
        assertTrue(f.ringer.state.value)
        assertEquals(listOf(2L), ringingIds)
    }

    /**
     * 番号：TEST-TIMER-04
     * 確かめること：読めないときに止めても、音が止まり、遅れて届く合図も取り消すこと。
     * 成功の条件：受付票は「失敗した」でも鳴り直さない。消せないだけなら、頼んだ時刻も消える。
     */
    @Test
    fun stop_storageFailure_cancelsWake() = runTest {
        start(1.minutes)
        due("09:01")
        sync()
        f.saved.failReads = true
        assertFailed(stop(1))
        assertFalse(f.ringer.state.value)
        assertTrue(state.timers.isEmpty())
        f.saved.failReads = false
        f.saved.failRemoves = true
        assertFailed(stop(1))
        assertTrue(f.waker.timers.isEmpty())
    }

    // endregion
}
