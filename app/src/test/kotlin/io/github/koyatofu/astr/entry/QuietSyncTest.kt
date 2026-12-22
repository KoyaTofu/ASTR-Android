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
class QuietSyncTest {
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
}
