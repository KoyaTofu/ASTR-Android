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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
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

    // region 状態の反映（全部成功か全部取り消し）

    /**
     * 番号：TEST-ARCH-08
     * 確かめること：「実行した」を返すと、下書きが本物の状態になり、変えた Call が残ること。
     * 成功の条件：受付票が Done(1) で、状態の count が 1 になり、changes の cause が渡した Call と同じもの。
     */
    @Test
    fun handle_done_commitsDraftAndRecordsCause() = runTest {
        val feature = CounterFeature(clock)
        val call = call()

        assertEquals(Receipt.Done(1), feature.increment(call))
        assertEquals(CounterState(count = 1), feature.state)
        assertSame(call, feature.changes.value.cause)
    }

    /**
     * 番号：TEST-ARCH-08
     * 確かめること：処理の途中で例外が出ても、下書きの変更が状態に残らないこと。
     * 成功の条件：受付票が Failed で、状態が初期値のままで、changes の cause が null のまま。
     */
    @Test
    fun handle_exception_returnsFailedAndKeepsState() = runTest {
        val feature = CounterFeature(clock)

        val receipt = feature.incrementThenThrow(call())

        assertTrue(receipt is Receipt.Failed)
        assertEquals(CounterState(), feature.state)
        assertNull(feature.changes.value.cause)
    }

    /**
     * 番号：TEST-ARCH-10
     * 確かめること：部品からキャンセルの例外が漏れてきても、呼び出し元が生きていれば失敗として扱うこと。
     * 成功の条件：例外が外に飛ばずに受付票が Failed で返り、状態が初期値のまま。
     */
    @Test
    fun handle_leakedCancellationFromCore_returnsFailedAndKeepsState() = runTest {
        val feature = CounterFeature(clock)

        val receipt = feature.leakCancellation(call())

        assertTrue(receipt is Receipt.Failed)
        assertEquals(CounterState(), feature.state)
    }

    // endregion

    // region 処理の時間上限とキャンセル

    /**
     * 番号：TEST-ARCH-06
     * 確かめること：処理が時間の上限を超えたら、状態を変えずに失敗を返すこと。
     * 成功の条件：受付票が Failed で、状態が初期値のまま。そのあとの呼び出しが Done(1) で通る。
     */
    @Test
    fun handle_overTimeout_returnsFailedAndKeepsState() = runTest {
        val feature = CounterFeature(clock, ConflictPolicy(timeout = 2.seconds))

        val receipt = feature.incrementThenHang(call())

        assertTrue(receipt is Receipt.Failed)
        assertEquals(CounterState(), feature.state)
        // 止まった処理のあとも、次の呼び出しは受け付ける
        assertEquals(Receipt.Done(1), feature.increment(call()))
    }

    /**
     * 番号：TEST-ARCH-10
     * 確かめること：呼び出し元がキャンセルされたら、キャンセルを通して順番待ちの鍵を放すこと。
     * 成功の条件：呼んだ Job がキャンセル済みになり、状態が初期値のまま。そのあとの呼び出しが Done(1) で通る。
     */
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

    // endregion

    // region 並行制御とデッドロック防止

    /**
     * 番号：TEST-ARCH-05
     * 確かめること：機能の処理中に同じ機能をもう一度呼んでも、止まらずに断ること。
     * 成功の条件：中の呼び出しの失敗が外の受付票として返り（Failed、原因は IllegalStateException）、状態が初期値のまま。テストが止まらずに終わる。
     */
    @Test
    fun handle_reentryFromSameFeature_failsWithoutDeadlock() = runTest {
        val feature = CounterFeature(clock)

        val receipt = feature.callSelf(call())

        // 中の呼び出しが失敗し、それが外の受付票として返る（止まらない）
        assertTrue(receipt is Receipt.Failed)
        assertTrue((receipt as Receipt.Failed).cause is IllegalStateException)
        assertEquals(CounterState(), feature.state)
    }

    /**
     * 番号：TEST-ARCH-09
     * 確かめること：同時に呼ばれても、1 つずつ順に処理されること。
     * 成功の条件：50 回同時に呼んだあと、count がちょうど 50 になる（更新が失われない）。
     */
    @Test
    fun handle_concurrentCalls_areProcessedOneByOne() = runTest {
        val feature = CounterFeature(clock)

        (1..50).map { async { feature.increment(call()) } }.awaitAll()

        assertEquals(50, feature.state.count)
    }

    /**
     * 番号：TEST-ARCH-15
     * 確かめること：仕事中に来た呼び出しは、待つ時間の上限を過ぎたら断られること。
     * 成功の条件：2 つ目の受付票が 1 秒後に Rejected（実行中）になり、状態は 1 つ目の分だけ変わる。
     */
    @Test
    fun handle_busyPastWaitTimeout_rejects() = runTest {
        val feature = CounterFeature(clock)
        val gate = CompletableDeferred<Unit>()
        val first = async { feature.incrementAfter(call(), gate) }
        runCurrent()

        val second = feature.increment(call())

        assertEquals(1_000L, testScheduler.currentTime)
        assertEquals(Receipt.Rejected(Feature.BUSY), second)
        assertEquals(CounterState(), feature.state)
        gate.complete(Unit)
        assertEquals(Receipt.Done(1), first.await())
    }

    /**
     * 番号：TEST-ARCH-16
     * 確かめること：待つ時間のうちに前の仕事が終われば、断られずに実行されること。
     * 成功の条件：900 ミリ秒で前の仕事が終わると、2 つ目の受付票が Done(2) になる。
     */
    @Test
    fun handle_busyWithinWaitTimeout_runs() = runTest {
        val feature = CounterFeature(clock)
        val gate = CompletableDeferred<Unit>()
        launch { feature.incrementAfter(call(), gate) }
        runCurrent()
        val second = async { feature.increment(call()) }

        advanceTimeBy(900)
        gate.complete(Unit)

        assertEquals(Receipt.Done(2), second.await())
    }

    /**
     * 番号：TEST-ARCH-17
     * 確かめること：待つ締め切りと鍵の受け取りが同じ時刻に重なっても、鍵が返されること。
     * 成功の条件：2 つ目がどちらの受付票になっても、その次の呼び出しが Done になる。
     */
    @Test
    fun handle_waitTimeoutRacesWithUnlock_releasesLock() = runTest {
        for (order in listOf(true, false)) {
            val feature = CounterFeature(clock)
            val gate = CompletableDeferred<Unit>()
            launch { feature.incrementAfter(call(), gate) }
            runCurrent()
            if (order) launch { delay(1_000).also { gate.complete(Unit) } }
            val second = async { feature.increment(call()) }
            runCurrent()
            if (!order) launch { delay(1_000).also { gate.complete(Unit) } }

            second.await()

            assertTrue(feature.increment(call()) is Receipt.Done)
        }
    }

    // endregion

    // region 途中の状態

    /**
     * 番号：TEST-ARCH-18
     * 確かめること：publish した状態は処理の途中で見え、失敗しても残ること。publish していない変更は捨てること。
     * 成功の条件：待っている間も失敗した後も、label が「途中」で count は 0 のまま。
     */
    @Test
    fun publish_isVisibleDuringBodyAndSurvivesFailure() = runTest {
        val feature = CounterFeature(clock)
        val gate = CompletableDeferred<Unit>()
        val running = async { feature.publishThenFail(call(), gate) }
        runCurrent()
        assertEquals(CounterState(label = "途中"), feature.state)

        gate.complete(Unit)

        assertTrue(running.await() is Receipt.Failed)
        assertEquals(CounterState(label = "途中"), feature.state)
    }

    // endregion

    // region 状態の変化の通知

    /**
     * 番号：TEST-ARCH-07
     * 確かめること：「実行した」でも状態の中身が同じなら、changes を更新しないこと。
     * 成功の条件：受付票は Done だが、changes の値が呼ぶ前と同じオブジェクトのまま。
     */
    @Test
    fun handle_doneWithSameState_doesNotUpdateChanges() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(action = "counter.set_label", input = "a"), "a")
        val before = feature.changes.value

        val receipt = feature.setLabel(call(action = "counter.set_label", input = "b"), "a")

        assertEquals(Receipt.Done(Unit), receipt)
        assertSame(before, feature.changes.value)
    }

    // endregion

    // region 振り返る履歴の上限

    /**
     * 番号：TEST-ARCH-01
     * 確かめること：振り返る履歴が、件数の上限（maxRecent）を超えて増えないこと。
     * 成功の条件：100 回実行しても、count は 100 で、履歴の件数は上限の 4 件のまま。
     */
    @Test
    fun recent_neverExceedsMaxRecent() = runTest {
        val feature = CounterFeature(clock, ConflictPolicy(maxRecent = 4))

        repeat(100) { feature.increment(call()) }

        assertEquals(100, feature.state.count)
        assertEquals(4, feature.recentCount)
    }

    /**
     * 番号：TEST-ARCH-01
     * 確かめること：振り返る時間（window）より古い呼び出しを捨てること。
     * 成功の条件：10 件ためて 6 分進めたあと 1 回呼ぶと、履歴が新しい 1 件だけになる。
     */
    @Test
    fun recent_dropsCallsOlderThanWindow() = runTest {
        val feature = CounterFeature(clock, ConflictPolicy(window = 5.minutes))
        repeat(10) { feature.increment(call()) }

        clock.advance(6.minutes)
        feature.increment(call())

        assertEquals(1, feature.recentCount)
    }

    // endregion

    // region ぶつかったときの既定の決まり

    /**
     * 番号：TEST-ARCH-12
     * 確かめること：同じ呼び出し元の種類から同じ内容が続いたら、1 回だけ実行すること（決まり 3）。
     * 成功の条件：2 回目の受付票が Rejected で、履歴が 1 件だけ。
     */
    @Test
    fun handle_sameCallerSameInputInARow_runsOnce() = runTest {
        val feature = CounterFeature(clock)

        feature.setLabel(call(action = "counter.set_label", input = "a"), "a")
        val second = feature.setLabel(call(action = "counter.set_label", input = "a"), "a")

        assertTrue(second is Receipt.Rejected)
        assertEquals(1, feature.recentCount)
    }

    /**
     * 番号：TEST-ARCH-12
     * 確かめること：同じ内容でも、振り返る時間を過ぎていればまた実行すること。
     * 成功の条件：6 分進めてから同じ内容で呼ぶと、受付票が Done になる。
     */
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

    /**
     * 番号：TEST-ARCH-12
     * 確かめること：ユーザーが直前に変えたものを AI が逆に変えようとしたら、確認を求めること（決まり 2）。
     * 成功の条件：AI の受付票が NeedsConfirmation で、ラベルがユーザーの値のまま。
     */
    @Test
    fun handle_aiReversingRecentUserAction_needsConfirmation() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(Caller.User, "counter.set_label", "user"), "user")

        val receipt = feature.setLabel(call(Caller.Ai, "counter.set_label", "ai"), "ai")

        assertTrue(receipt is Receipt.NeedsConfirmation)
        assertEquals("user", feature.state.label)
    }

    /**
     * 番号：TEST-ARCH-12
     * 確かめること：ユーザーの操作が振り返る時間より前なら、AI の変更をそのまま実行すること。
     * 成功の条件：6 分進めてから AI が呼ぶと、受付票が Done で、ラベルが AI の値になる。
     */
    @Test
    fun handle_aiAfterUserActionOutsideWindow_runs() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(Caller.User, "counter.set_label", "user"), "user")

        clock.advance(6.minutes)
        val receipt = feature.setLabel(call(Caller.Ai, "counter.set_label", "ai"), "ai")

        assertEquals(Receipt.Done(Unit), receipt)
        assertEquals("ai", feature.state.label)
    }

    /**
     * 番号：TEST-ARCH-12
     * 確かめること：後から来た呼び出しが勝つこと（決まり 1）。
     * 成功の条件：AI のあとにユーザーが呼ぶと、受付票が Done で、ラベルがユーザーの値になる。
     */
    @Test
    fun handle_laterUserCall_wins() = runTest {
        val feature = CounterFeature(clock)
        feature.setLabel(call(Caller.Ai, "counter.set_label", "ai"), "ai")

        val receipt = feature.setLabel(call(Caller.User, "counter.set_label", "user"), "user")

        assertEquals(Receipt.Done(Unit), receipt)
        assertEquals("user", feature.state.label)
    }

    // endregion
}
