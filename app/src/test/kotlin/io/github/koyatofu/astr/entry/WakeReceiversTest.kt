package io.github.koyatofu.astr.entry

import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import io.github.koyatofu.astr.remote.RemoteFixture
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WakeReceiversTest {
    private val x = RemoteFixture()
    private val waker = x.quietParts.waker
    private val sync = QuietSync(x.events, waker, x.clock)

    // region 受信口

    /**
     * 番号：TEST-QUIET-13
     * 確かめること：起こされたら合わせ、失敗したら 1 分後にもう一度起こしてもらうこと。
     * 成功の条件：できたら次に見直す時刻を頼み、読めなければ 1 分後を頼む。
     */
    @Test
    fun run_syncsOrRetriesLater() = runTest {
        x.quietParts.addQuietTime("12:00", "13:00")
        sync.run()
        assertEquals(AstrMode.NORMAL, x.quiet.state.mode)
        assertEquals(at("12:00"), waker.quietAt)

        x.timetables.failReads = true
        sync.run()
        assertEquals(x.clock.now() + 1.minutes, waker.quietAt)
    }

    /**
     * 番号：TEST-QUIET-13
     * 確かめること：前の仕事が終わらなくても、受信口が 9 秒で終わること。
     * 成功の条件：OS に止められる前に戻り、1 分後にもう一度起こしてもらう。
     */
    @Test
    fun run_busyFeature_givesUpInTime() = runTest {
        x.quietParts.saved.hangReads = true
        val busy = List(3) { async { x.events.syncQuietMode() } }
        testScheduler.runCurrent()
        val started = currentTime
        sync.run()
        assertTrue(currentTime - started <= 9.seconds.inWholeMilliseconds)
        assertEquals(x.clock.now() + 1.minutes, waker.quietAt)
        busy.forEach { it.cancel() }
    }

    // endregion

    // region タイマーの受信口

    /**
     * 番号：TEST-TIMER-05
     * 確かめること：受信口がタイマーを合わせられなければ、1 分後にもう一度起こしてもらうこと。
     * 成功の条件：できたら頼まず、読めなければ 1 分後を頼む。
     */
    @Test
    fun timerSync_retriesLater() = runTest {
        val timers = TimerSync(x.events, x.timerParts.ringer, waker, x.clock)
        timers.run()
        assertEquals(null, waker.timerSyncAt)
        x.timerParts.saved.failReads = true
        timers.run()
        assertEquals(x.clock.now() + 1.minutes, waker.timerSyncAt)
    }

    /**
     * 番号：TEST-TIMER-06
     * 確かめること：時刻の合図が届くと、データベースが使えなくても、聞かないモード中でも、すぐ鳴ること。
     * 成功の条件：読み終わるのを待たずに鳴り始め、読めなくても鳴り続ける。
     */
    @Test
    fun timerDue_ringsBeforeAnythingElse() = runTest {
        val parts = x.timerParts
        x.user.startQuietMode(null)
        parts.saved.readDelay = 60.seconds
        val timers = TimerSync(x.events, parts.ringer, waker, x.clock)
        val receiving = async { timers.ringAndRun() }
        testScheduler.runCurrent()
        assertEquals(AstrMode.QUIET, x.quietParts.mode.current())
        assertTrue(parts.ringer.state.value)
        receiving.await()
        assertTrue(parts.ringer.state.value)
        assertEquals(x.clock.now() + 1.minutes, waker.timerSyncAt)
    }

    // endregion
}
