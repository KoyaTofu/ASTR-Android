package io.github.koyatofu.astr.core.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.koyatofu.astr.MainActivity
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.core.time.toClockText
import io.github.koyatofu.astr.data.timer.SavedTimer
import io.github.koyatofu.astr.entry.RingActionReceiver
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Provider
import kotlin.time.Clock

/** 鳴らせなかったタイマーを、通知で知らせる部品。 */
interface TimerNotifier {
    /** 同じタイマーの通知は上書きする。 */
    fun showMissed(timer: SavedTimer)
}

/** タイマーの通知。音は [io.github.koyatofu.astr.core.alarm.AlarmRinger] が出すので、通知では鳴らさない。 */
class AndroidTimerNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val clock: Clock,
    private val zone: Provider<ZoneId>
) : TimerNotifier {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** 鳴っている間、出し続ける通知。 */
    fun ringing(): Notification {
        val stop = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, RingActionReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return builder()
            .setContentTitle(context.getString(R.string.notify_timer_ringing))
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .addAction(
                Notification.Action
                    .Builder(null, context.getString(R.string.timer_stop), stop)
                    .build()
            )
            .build()
    }

    /** 常駐サービスを始められなかったときに、同じ通知を自分で出す。 */
    fun showRinging() = manager.notify(RINGING_ID, ringing())

    fun hideRinging() = manager.cancel(RINGING_ID)

    override fun showMissed(timer: SavedTimer) {
        val name = timer.label ?: context.getString(R.string.timer_no_label)
        val due = timer.dueAt.toClockText(clock.now(), zone.get())
        val text = context.getString(R.string.notify_timer_missed, name, due)
        val missed = builder().setContentTitle(text).setAutoCancel(true).build()
        manager.notify("missed", timer.id.toInt(), missed)
    }

    private fun builder(): Notification.Builder {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.notify_timer_channel),
                NotificationManager.IMPORTANCE_HIGH
            ).apply { setSound(null, null) }
        )
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_orb)
            .setContentIntent(open)
    }

    companion object {
        const val RINGING_ID = 3
        private const val CHANNEL = "timer"
    }
}
