package io.github.koyatofu.astr.core.alarm

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Vibrator
import android.os.VibratorManager
import androidx.test.core.app.ApplicationProvider
import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.core.notify.AndroidTimerNotifier
import io.github.koyatofu.astr.core.time.AlarmManagerWakeScheduler
import io.github.koyatofu.astr.data.timer.SavedTimer
import io.github.koyatofu.astr.entry.TimerReceiver
import io.github.koyatofu.astr.feature.quietmode.QuietFixture
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowMediaPlayer

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AndroidAlarmRingerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val vibrator: Vibrator =
        context.getSystemService(VibratorManager::class.java).defaultVibrator

    private val players = mutableListOf<MediaPlayer>()

    @Before
    fun setUp() {
        ShadowMediaPlayer.setMediaInfoProvider { ShadowMediaPlayer.MediaInfo(1_000, 0) }
        ShadowMediaPlayer.setCreateListener { player, _ -> players += player }
    }

    // region 鳴らす

    /**
     * 番号：TEST-TIMER-07
     * 確かめること：二重に鳴らしても 1 つだけ鳴り、最後に鳴らしてから 5 分で自分で止まること。
     * 成功の条件：途中で鳴らし直すとそこから 5 分続き、バイブも一緒に始まって止まる。
     */
    @Test
    fun ring_stopsFiveMinutesAfterLastRing() = runTest {
        val ringer = AndroidAlarmRinger(context, backgroundScope)
        ringer.ring()
        assertTrue(ringer.state.value)
        assertTrue(shadowOf(vibrator).isVibrating)
        val first = players.single()
        assertTrue(first.isLooping)
        assertTrue(first.isPlaying)
        advanceTimeBy(3.minutes)
        ringer.ring()
        advanceTimeBy(5.minutes - 1.seconds)
        assertTrue(ringer.state.value)
        assertEquals(listOf(first), players)
        advanceTimeBy(2.seconds)
        assertFalse(ringer.state.value)
        assertFalse(shadowOf(vibrator).isVibrating)
    }

    // endregion

    // region 頼む、知らせる

    /**
     * 番号：TEST-TIMER-06
     * 確かめること：タイマーの時刻に、時刻ちょうどの頼み方で受信口を起こすこと。
     * 成功の条件：番号ごとに頼みが残り、取り消すとそれだけが消える。権限がなければ遅れてもよい頼み方になる。
     */
    @Test
    fun wakeTimerAt_usesAlarmClock() {
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        val waker = AlarmManagerWakeScheduler(context)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        waker.wakeTimerAt(1, at("09:03")).getOrThrow()
        waker.wakeTimerAt(2, at("09:05")).getOrThrow()
        waker.wakeQuietAt(at("12:00"))
        assertEquals(3, alarms.scheduledAlarms.size)
        assertNotNull(alarms.peekNextScheduledAlarm()?.alarmClockInfo)
        assertNotNull(
            PendingIntent.getBroadcast(
                context,
                1,
                Intent(context, TimerReceiver::class.java),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
        )

        waker.cancelTimer(1)
        assertEquals(
            listOf(at("09:05"), at("12:00")).map { it.toEpochMilliseconds() },
            alarms.scheduledAlarms.map { it.triggerAtMs }.sorted()
        )
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        assertFalse(waker.canWakeExactly())
        assertTrue(waker.wakeTimerAt(3, at("09:04")).isSuccess)
    }

    /**
     * 番号：TEST-TIMER-05
     * 確かめること：鳴らせなかったタイマーの通知が、同じタイマーで増えないこと。
     * 成功の条件：同じ番号は上書きされ、別の番号は別の通知になる。
     */
    @Test
    fun showMissed_overwritesSameTimer() {
        val notifier = AndroidTimerNotifier(context, FakeClock(at("09:10"))) { QuietFixture.ZONE }
        val timer = SavedTimer(1, "パスタ", at("09:03"))
        notifier.showMissed(timer)
        notifier.showMissed(timer)
        notifier.showMissed(timer.copy(id = 2, label = null))
        val shown = shadowOf(context.getSystemService(NotificationManager::class.java))
        assertEquals(2, shown.size())
    }

    // endregion
}
