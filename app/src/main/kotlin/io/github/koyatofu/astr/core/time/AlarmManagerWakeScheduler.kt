package io.github.koyatofu.astr.core.time

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.koyatofu.astr.MainActivity
import io.github.koyatofu.astr.entry.TimerReceiver
import io.github.koyatofu.astr.entry.WakeReceiver
import javax.inject.Inject
import kotlin.time.Instant

/** Android のアラームで起こしてもらう。スマホを起動し直すと消えるので、受信口が頼み直す。 */
class AlarmManagerWakeScheduler @Inject constructor(
    @param:ApplicationContext private val context: Context
) : WakeScheduler {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    override fun wakeQuietAt(at: Instant?) {
        val wake = broadcast(Intent(context, WakeReceiver::class.java))
        if (at == null) {
            alarms.cancel(wake)
        } else {
            wakeRoughlyAt(at, wake)
        }
    }

    override fun canWakeExactly(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()

    override fun wakeTimerAt(id: Long, at: Instant): Result<Unit> = try {
        if (canWakeExactly()) {
            // 深いスリープ中でも、続けて鳴らせる頼み方。状態バーに時計の印が出る
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE
            )
            alarms.setAlarmClock(
                AlarmManager.AlarmClockInfo(at.toEpochMilliseconds(), open),
                timer(id)
            )
        } else {
            wakeRoughlyAt(at, timer(id))
        }
        Result.success(Unit)
    } catch (e: RuntimeException) {
        // 確かめた直後に権限が外れた、頼める数を超えたなど
        Result.failure(e)
    }

    override fun cancelTimer(id: Long) = alarms.cancel(timer(id))

    override fun wakeTimerSyncAt(at: Instant) = wakeRoughlyAt(
        at,
        broadcast(Intent(context, WakeReceiver::class.java).setAction(WakeReceiver.ACTION_TIMERS))
    )

    private fun timer(id: Long) = broadcast(Intent(context, TimerReceiver::class.java), id.toInt())

    private fun wakeRoughlyAt(at: Instant, wake: PendingIntent) =
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toEpochMilliseconds(), wake)

    private fun broadcast(intent: Intent, code: Int = 0): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            code,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
}
