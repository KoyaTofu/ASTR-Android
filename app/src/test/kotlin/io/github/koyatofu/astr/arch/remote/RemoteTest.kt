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

    @Test
    fun press_exceptionInSend_returnsFailedAndRecordsIt() = runTest {
        val receipt = remote.explode()

        assertTrue(receipt is Receipt.Failed)
        assertEquals(receipt, log.entries.value.single().receipt)
    }

    @Test
    fun press_leakedCancellation_returnsFailedAndRecordsIt() = runTest {
        val receipt = remote.leakCancellation()

        assertTrue(receipt is Receipt.Failed)
        assertEquals(receipt, log.entries.value.single().receipt)
    }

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

    @Test
    fun press_chainAtLimit_isAccepted() = runTest {
        var cause: Call? = null
        repeat(Remote.MAX_CHAIN) {
            cause = Call(Caller.Event, "chain", it, clock.now(), cause)
        }

        assertEquals(Receipt.Done(1), remote.increment(cause = cause))
    }

    @Test
    fun call_depthCountsCauses() {
        val first = Call(Caller.User, "a", null, clock.now())
        val second = Call(Caller.Event, "b", null, clock.now(), cause = first)

        assertEquals(0, first.depth)
        assertEquals(1, second.depth)
    }
}
