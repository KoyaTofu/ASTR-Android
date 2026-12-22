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
import io.github.koyatofu.astr.entry.QuietActionReceiver
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Provider
import kotlin.time.Clock
import kotlin.time.Instant

/** 聞かないモード中の通知。通知の権限がなければ、見えないだけになる。 */
class AndroidQuietNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val clock: Clock,
    private val zone: Provider<ZoneId>
) : QuietNotifier {
    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun show(until: Instant?, releasable: Boolean) {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.notify_quiet_channel),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        val text = until
            ?.let {
                context.getString(
                    R.string.notify_quiet_until,
                    it.toClockText(clock.now(), zone.get())
                )
            }
            ?: context.getString(R.string.notify_quiet_until_released)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_quiet)
            .setContentTitle(context.getString(R.string.notify_quiet_title))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (releasable) builder.addAction(releaseAction())
        manager.notify(ID, builder.build())
    }

    override fun hide() = manager.cancel(ID)

    private fun releaseAction(): Notification.Action {
        val release = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, QuietActionReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Action
            .Builder(null, context.getString(R.string.quiet_release), release)
            .build()
    }

    private companion object {
        const val ID = 2
        const val CHANNEL = "quiet"
    }
}
