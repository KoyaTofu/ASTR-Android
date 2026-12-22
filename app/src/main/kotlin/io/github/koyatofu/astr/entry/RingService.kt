package io.github.koyatofu.astr.entry

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.core.alarm.AlarmRinger
import io.github.koyatofu.astr.core.notify.AndroidTimerNotifier
import io.github.koyatofu.astr.core.time.WakeScheduler
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** 音が鳴っている間だけ動く常駐サービス。画面を閉じていても、鳴らし続けられるようにする。 */
@AndroidEntryPoint
class RingService : Service() {
    @Inject lateinit var ringer: AlarmRinger

    @Inject lateinit var notifier: AndroidTimerNotifier

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    private var watching: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            val id = AndroidTimerNotifier.RINGING_ID
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
                startForeground(id, notifier.ringing(), type)
            } else {
                startForeground(id, notifier.ringing())
            }
        } catch (e: RuntimeException) {
            // 音はもう鳴っている。通知だけを出す
            Log.w("RingService", "鳴らす間の常駐を始められない", e)
            notifier.showRinging()
            stopSelf()
            return START_NOT_STICKY
        }
        watching?.cancel()
        watching = scope.launch {
            ringer.state.first { !it }
            // すぐ次が鳴り始めていたら、新しい開始が届いているので止まらない
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watching?.cancel()
        super.onDestroy()
    }
}

/** 音が鳴り始めたら [RingService] を動かす。だれが鳴らしたかは問わない。 */
@Singleton
class RingServiceStarter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val ringer: AlarmRinger,
    private val waker: WakeScheduler,
    private val notifier: AndroidTimerNotifier,
    @param:ApplicationScope private val scope: CoroutineScope
) {
    fun start() {
        scope.launch {
            ringer.state.collect { ringing ->
                if (ringing) startService() else notifier.hideRinging()
            }
        }
    }

    private fun startService() {
        // Android 14 からは、正確な時刻の権限がないと、この種類の常駐を始められない
        if (!waker.canWakeExactly()) return notifier.showRinging()
        try {
            context.startForegroundService(Intent(context, RingService::class.java))
        } catch (e: IllegalStateException) {
            Log.w("RingServiceStarter", "裏にいるので、鳴らす間の常駐を始められない", e)
            notifier.showRinging()
        }
    }
}
