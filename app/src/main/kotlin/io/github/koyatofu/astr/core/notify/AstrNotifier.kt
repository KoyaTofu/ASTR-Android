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
import javax.inject.Inject
import javax.inject.Singleton

/** ASTR 自身の通知を作る部品（C5-4）。 */
@Singleton
class AstrNotifier @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** 声の会話中に出し続ける通知。[end] は「終える」を押したときに動かすもの。 */
    fun voice(end: PendingIntent): Notification {
        manager.createNotificationChannel(
            NotificationChannel(
                VOICE_CHANNEL,
                context.getString(R.string.notify_voice_channel),
                NotificationManager.IMPORTANCE_LOW
            )
        )
        return Notification.Builder(context, VOICE_CHANNEL)
            .setSmallIcon(R.drawable.ic_orb)
            .setContentTitle(context.getString(R.string.notify_voice_title))
            .setContentIntent(openApp())
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    null,
                    context.getString(R.string.conversation_end),
                    end
                ).build()
            )
            .build()
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_IMMUTABLE
    )

    companion object {
        const val VOICE_ID = 1
        private const val VOICE_CHANNEL = "voice"
    }
}
