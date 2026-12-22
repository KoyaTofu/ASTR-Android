package io.github.koyatofu.astr.core.mode

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.core.voice.HearingProblem
import io.github.koyatofu.astr.core.voice.MicrophoneGate
import kotlin.time.Duration.Companion.minutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModeControllerTest {
    // region 見張りが遅れたとき

    /**
     * 番号：TEST-QUIET-18
     * 確かめること：次に聞かない時間が始まる時刻を過ぎたら、見張りが動く前でもマイクが開かないこと。
     * 成功の条件：時刻ちょうどから、マイク管理が「聞かないモード」を理由に断る。
     */
    @Test
    fun quietTimeStarted_blocksMicrophoneBeforeSync() {
        val clock = FakeClock()
        val mode = ModeController(clock)
        val gate = MicrophoneGate(mode) { true }
        assertEquals(HearingProblem.QUIET, gate.problem())

        mode.set(AstrMode.NORMAL, quietFrom = clock.now() + 10.minutes)
        assertNull(gate.problem())
        assertFalse(mode.quietTimeStarted())

        clock.advance(10.minutes)
        assertEquals(HearingProblem.QUIET, gate.problem())
        assertTrue(mode.quietTimeStarted())
        mode.set(AstrMode.NORMAL)
        assertNull(gate.problem())
    }

    // endregion
}
