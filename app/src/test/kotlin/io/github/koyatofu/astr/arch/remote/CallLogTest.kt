package io.github.koyatofu.astr.arch.remote

import io.github.koyatofu.astr.arch.FakeClock
import org.junit.Assert.assertEquals
import org.junit.Test

class CallLogTest {
    private val clock = FakeClock()

    // region 記録の件数の上限

    /**
     * 番号：TEST-ARCH-02
     * 確かめること：記録が件数の上限を超えたら、古いものから捨てること。
     * 成功の条件：上限 3 件で 10 件記録すると、残るのは最後の 3 件（入力 7、8、9）だけ。
     */
    @Test
    fun record_beyondCapacity_dropsOldestFirst() {
        val log = CallLog(capacity = 3)

        repeat(10) { log.record(Call(Caller.User, "a", it, clock.now()), Receipt.Done(it)) }

        assertEquals(listOf(7, 8, 9), log.entries.value.map { it.call.input })
    }

    /**
     * 番号：TEST-ARCH-02
     * 確かめること：上限に 0 件を渡したら、作る時点で断ること。
     * 成功の条件：IllegalArgumentException が投げられる。
     */
    @Test(expected = IllegalArgumentException::class)
    fun constructor_zeroCapacity_isRejected() {
        CallLog(capacity = 0)
    }

    // endregion
}
