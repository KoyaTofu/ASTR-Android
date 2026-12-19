package io.github.koyatofu.astr.arch.feature

import io.github.koyatofu.astr.arch.CounterFeature
import io.github.koyatofu.astr.arch.CounterState
import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeatureTest {
    private val clock = FakeClock()
    private var seq = 0

    // 入力を毎回変えて、重複の判定に引っかからないようにする
    private fun call(
        caller: Caller = Caller.User,
        action: String = "counter.increment",
        input: Any? = seq++
    ) = Call(caller, action, input, clock.now())

    @Test
    fun handle_done_commitsDraftAndRecordsCause() = runTest {
        val feature = CounterFeature(clock)
        val call = call()

        assertEquals(Receipt.Done(1), feature.increment(call))
        assertEquals(CounterState(count = 1), feature.state)
        assertSame(call, feature.changes.value.cause)
    }

    @Test
    fun handle_exception_returnsFailedAndKeepsState() = runTest {
        val feature = CounterFeature(clock)

        val receipt = feature.incrementThenThrow(call())

        assertTrue(receipt is Receipt.Failed)
        assertEquals(CounterState(), feature.state)
        assertNull(feature.changes.value.cause)
    }

    @Test
    fun handle_overTimeout_returnsFailedAndKeepsState() = runTest {
        val feature = CounterFeature(clock, ConflictPolicy(timeout = 2.seconds))

        val receipt = feature.incrementThenHang(call())

        assertTrue(receipt is Receipt.Failed)
        assertEquals(CounterState(), feature.state)
        // 止まった処理のあとも、次の呼び出しは受け付ける
        assertEquals(Receipt.Done(1), feature.increment(call()))
    }

    @Test
    fun handle_leakedCancellationFromCore_returnsFailedAndKeepsState() = runTest {
        val feature = CounterFeature(clock)

        val receipt = feature.leakCancellation(call())

        assertTrue(receipt is Receipt.Failed)
        assertEquals(CounterState(), feature.state)
    }

    @Test
    fun handle_callerCancelled_propagatesCancellationAndReleasesLock() = runTest {
        val feature = CounterFeature(clock, ConflictPolicy(timeout = 1.hours))
        val job = launch { feature.incrementThenHang(call()) }
        runCurrent()

        job.cancelAndJoin()

        assertTrue(job.isCancelled)
        assertEquals(CounterState(), feature.state)
        // キャンセルのあとも、次の呼び出しは待たされずに通る
        assertEquals(Receipt.Done(1), feature.increment(call()))
    }

    @Test
    fun handle_reentryFromSameFeature_failsWithoutDeadlock() = runTest {
        val feature = CounterFeature(clock)

        val receipt = feature.callSelf(call())

        // 中の呼び出しが失敗し、それが外の受付票として返る（止まらない）
        assertTrue(receipt is Receipt.Failed)
        assertTrue((receipt as Receipt.Failed).cause is IllegalStateException)
        assertEquals(CounterState(), feature.state)
    }

    @Test
    fun handle_concurrentCalls_areProcessedOneByOne() = runTest {
        val feature = CounterFeature(clock)

        (1..50).map { async { feature.increment(call()) } }.awaitAll()

        assertEquals(50, feature.state.count)
    }

    @Test
    fun handle_doneWithSameState_doesNotUpdateChanges() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(action = "counter.set_label", input = "a"), "a")
        val before = feature.changes.value

        val receipt = feature.setLabel(call(action = "counter.set_label", input = "b"), "a")

        assertEquals(Receipt.Done(Unit), receipt)
        assertSame(before, feature.changes.value)
    }

    @Test
    fun recent_neverExceedsMaxRecent() = runTest {
        val feature = CounterFeature(clock, ConflictPolicy(maxRecent = 4))

        repeat(100) { feature.increment(call()) }

        assertEquals(100, feature.state.count)
        assertEquals(4, feature.recentCount)
    }

    @Test
    fun recent_dropsCallsOlderThanWindow() = runTest {
        val feature = CounterFeature(clock, ConflictPolicy(window = 5.minutes))
        repeat(10) { feature.increment(call()) }

        clock.advance(6.minutes)
        feature.increment(call())

        assertEquals(1, feature.recentCount)
    }

    @Test
    fun handle_sameCallerSameInputInARow_runsOnce() = runTest {
        val feature = CounterFeature(clock)

        feature.setLabel(call(action = "counter.set_label", input = "a"), "a")
        val second = feature.setLabel(call(action = "counter.set_label", input = "a"), "a")

        assertTrue(second is Receipt.Rejected)
        assertEquals(1, feature.recentCount)
    }

    @Test
    fun handle_sameInputAfterWindow_runsAgain() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(action = "counter.set_label", input = "a"), "a")

        clock.advance(6.minutes)

        assertEquals(
            Receipt.Done(Unit),
            feature.setLabel(call(action = "counter.set_label", input = "a"), "a")
        )
    }

    @Test
    fun handle_aiReversingRecentUserAction_needsConfirmation() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(Caller.User, "counter.set_label", "user"), "user")

        val receipt = feature.setLabel(call(Caller.Ai, "counter.set_label", "ai"), "ai")

        assertTrue(receipt is Receipt.NeedsConfirmation)
        assertEquals("user", feature.state.label)
    }

    @Test
    fun handle_aiAfterUserActionOutsideWindow_runs() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(Caller.User, "counter.set_label", "user"), "user")

        clock.advance(6.minutes)
        val receipt = feature.setLabel(call(Caller.Ai, "counter.set_label", "ai"), "ai")

        assertEquals(Receipt.Done(Unit), receipt)
        assertEquals("ai", feature.state.label)
    }

    @Test
    fun handle_laterUserCall_wins() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(Caller.Ai, "counter.set_label", "ai"), "ai")

        val receipt = feature.setLabel(call(Caller.User, "counter.set_label", "user"), "user")

        assertEquals(Receipt.Done(Unit), receipt)
        assertEquals("user", feature.state.label)
    }
}
