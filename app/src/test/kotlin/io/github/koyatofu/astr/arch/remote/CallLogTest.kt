package io.github.koyatofu.astr.arch.remote

import io.github.koyatofu.astr.arch.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Test

class CallLogTest {
    private val clock = FakeClock()

    @Test
    fun record_beyondCapacity_dropsOldestFirst() {
        val log = CallLog(capacity = 3)

        repeat(10) { log.record(Call(Caller.User, "a", it, clock.now()), Receipt.Done(it)) }

        assertEquals(listOf(7, 8, 9), log.entries.value.map { it.call.input })
    }

    @Test(expected = IllegalArgumentException::class)
    fun constructor_zeroCapacity_isRejected() {
        CallLog(capacity = 0)
    }
}
