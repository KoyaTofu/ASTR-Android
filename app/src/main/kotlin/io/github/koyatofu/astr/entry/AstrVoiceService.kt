package io.github.koyatofu.astr.entry

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.core.notify.AstrNotifier
import io.github.koyatofu.astr.frontdesk.TwinFrontDesk
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 声の会話の間だけ動く常駐サービス。画面を閉じても、窓口係が聞く・話すを続けられるようにする。
 *
 * 会話の中身には触れない。声の会話が終わったら、自分で止まる。
 */
@AndroidEntryPoint
class AstrVoiceService : Service() {
    @Inject lateinit var desk: TwinFrontDesk

    @Inject lateinit var notifier: AstrNotifier

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    private var watching: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_END) scope.launch { desk.endVoice() }
        val end = PendingIntent.getService(
            this,
            0,
            Intent(this, AstrVoiceService::class.java).setAction(ACTION_END),
            PendingIntent.FLAG_IMMUTABLE
        )
        try {
            startForeground(
                AstrNotifier.VOICE_ID,
                notifier.voice(end),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } catch (e: RuntimeException) {
            // 裏に回った直後など、OS が許さないことがある。画面を開いている間は、サービスなしで話せる
            Log.w(TAG, "声の会話の常駐を始められない", e)
            stopSelf()
            return START_NOT_STICKY
        }
        watching?.cancel()
        watching = scope.launch {
            desk.state.first { !it.inVoice }
            // すぐ次の声の会話が始まっていたら、新しい開始が届いているので止まらない
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watching?.cancel()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "AstrVoiceService"
        const val ACTION_END = "io.github.koyatofu.astr.END_VOICE"
    }
}

/** 声の会話が始まったら、[AstrVoiceService] を動かす。 */
@Singleton
class VoiceServiceStarter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val desk: TwinFrontDesk,
    @param:ApplicationScope private val scope: CoroutineScope
) {
    fun start() {
        scope.launch {
            desk.state.map { it.inVoice }.distinctUntilChanged().collect { inVoice ->
                if (inVoice) startService()
            }
        }
    }

    private fun startService() {
        try {
            context.startForegroundService(Intent(context, AstrVoiceService::class.java))
        } catch (e: IllegalStateException) {
            Log.w("VoiceServiceStarter", "裏にいるので、声の会話の常駐を始められない", e)
        }
    }
}
