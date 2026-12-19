package io.github.koyatofu.astr.arch.remote

import io.github.koyatofu.astr.arch.CounterFeature
import io.github.koyatofu.astr.arch.CounterRemote
import io.github.koyatofu.astr.arch.FakeClock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteTest {
    private val clock = FakeClock()
    private val log = CallLog(capacity = 100)
    private val feature = CounterFeature(clock)
    private val remote = CounterRemote(feature, Caller.Ai, log, clock)

    // region 呼び出し元の種類と記録

    /**
     * 番号：TEST-ARCH-11
     * 確かめること：ボタンを押すと、呼び出し元の種類・操作の名前・時刻が付いた Call で機能を呼び、記録に残すこと。
     * 成功の条件：受付票が Done(1) で、記録が 1 件だけあり、その Call の種類が Ai、操作が counter.increment、時刻が時計の今で、受付票も同じもの。
     */
    @Test
    fun press_attachesCallerAndRecordsReceipt() = runTest {
        val receipt = remote.increment()

        assertEquals(Receipt.Done(1), receipt)
        val entry = log.entries.value.single()
        assertEquals(Caller.Ai, entry.call.caller)
        assertEquals("counter.increment", entry.call.action)
        assertEquals(clock.now, entry.call.at)
        assertEquals(receipt, entry.receipt)
    }

    /**
     * 番号：TEST-ARCH-03
     * 確かめること：Call の深さが、きっかけの Call をたどった数になること。
     * 成功の条件：きっかけのない Call は深さ 0、それをきっかけにした Call は深さ 1。
     */
    @Test
    fun call_depthCountsCauses() {
        val first = Call(Caller.User, "a", null, clock.now())
        val second = Call(Caller.Event, "b", null, clock.now(), cause = first)

        assertEquals(0, first.depth)
        assertEquals(1, second.depth)
    }

    // endregion

    // region 例外を受付票に変える

    /**
     * 番号：TEST-ARCH-11
     * 確かめること：機能を呼ぶ途中で例外が出ても、外に飛ばさず「失敗した」として記録すること。
     * 成功の条件：受付票が Failed で、記録が 1 件あり、その受付票も同じもの。
     */
    @Test
    fun press_exceptionInSend_returnsFailedAndRecordsIt() = runTest {
        val receipt = remote.explode()

        assertTrue(receipt is Receipt.Failed)
        assertEquals(receipt, log.entries.value.single().receipt)
    }

    /**
     * 番号：TEST-ARCH-10
     * 確かめること：キャンセルの例外が漏れてきても、呼び出し元が生きていれば「失敗した」として記録すること。
     * 成功の条件：例外が外に飛ばずに受付票が Failed で返り、記録の受付票も同じもの。
     */
    @Test
    fun press_leakedCancellation_returnsFailedAndRecordsIt() = runTest {
        val receipt = remote.leakCancellation()

        assertTrue(receipt is Receipt.Failed)
        assertEquals(receipt, log.entries.value.single().receipt)
    }

    // endregion

    // region 連鎖の深さの上限

    /**
     * 番号：TEST-ARCH-03
     * 確かめること：連鎖の深さが上限（MAX_CHAIN）を超えたら、機能を呼ばずに断ること。
     * 成功の条件：受付票が Rejected で、機能の count が 0 のまま。断ったことも記録に残る。
     */
    @Test
    fun press_chainDeeperThanLimit_isRejectedWithoutCallingFeature() = runTest {
        var cause: Call? = null
        repeat(Remote.MAX_CHAIN + 1) {
            cause = Call(Caller.Event, "chain", it, clock.now(), cause)
        }
        // cause の深さは MAX_CHAIN なので、次の呼び出しは上限を超える

        val receipt = remote.increment(cause = cause)

        assertTrue(receipt is Receipt.Rejected)
        assertEquals(0, feature.state.count)
        assertEquals(receipt, log.entries.value.single().receipt)
    }

    /**
     * 番号：TEST-ARCH-03
     * 確かめること：連鎖の深さがちょうど上限なら、まだ受け付けること。
     * 成功の条件：受付票が Done(1) になる。
     */
    @Test
    fun press_chainAtLimit_isAccepted() = runTest {
        var cause: Call? = null
        repeat(Remote.MAX_CHAIN) {
            cause = Call(Caller.Event, "chain", it, clock.now(), cause)
        }

        assertEquals(Receipt.Done(1), remote.increment(cause = cause))
    }

    // endregion
}
