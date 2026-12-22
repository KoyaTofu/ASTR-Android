package io.github.koyatofu.astr.core.time

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.koyatofu.astr.entry.WakeReceiver
import javax.inject.Inject
import kotlin.time.Instant

/** Android のアラームで起こしてもらう。スマホを起動し直すと消えるので、受信口が頼み直す。 */
class AlarmManagerWakeScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context
) : WakeScheduler {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    override fun wakeQuietAt(at: Instant?) {
        val wake = PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, WakeReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        if (at == null) {
            alarms.cancel(wake)
        } else {
            alarms.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                at.toEpochMilliseconds(),
                wake
            )
        }
    }
}
