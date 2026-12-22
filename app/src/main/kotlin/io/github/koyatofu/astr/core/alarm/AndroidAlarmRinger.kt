package io.github.koyatofu.astr.core.alarm

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.arch.core.StatefulCore
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** アプリに入れてある音を、アラームの音量で鳴らす。音が出せなくても、バイブと通知は続ける。 */
@Singleton
class AndroidAlarmRinger @Inject constructor(
    @param:ApplicationContext private val context: Context,
    @param:ApplicationScope private val scope: CoroutineScope
) : StatefulCore<Boolean>(initial = false),
    AlarmRinger {
    private val vibrator = context.vibrator()
    private var player: MediaPlayer? = null
    private var limit: Job? = null

    @Synchronized
    override fun ring() {
        limit?.cancel()
        limit = scope.launch {
            delay(RING_LIMIT)
            stopIfCurrent(currentCoroutineContext()[Job])
        }
        if (state.value) return
        attempt("バイブ") {
            vibrator.vibrateAsAlarm()
        }
        attempt("音") {
            player = MediaPlayer.create(context, R.raw.timer_beep, ALARM_SOUND, 0)?.apply {
                isLooping = true
                start()
            }
        }
        update { true }
    }

    // 締め切りが来たのと同時に鳴らし直されていたら、止めない
    @Synchronized
    private fun stopIfCurrent(expired: Job?) {
        if (limit === expired) stop()
    }

    @Synchronized
    override fun stop() {
        limit?.cancel()
        attempt("音の停止") { player?.release() }
        player = null
        attempt("バイブの停止") { vibrator.cancel() }
        update { false }
    }

    // どれか 1 つがだめでも、残りで知らせる
    private fun attempt(what: String, action: () -> Unit) {
        try {
            action()
        } catch (e: RuntimeException) {
            Log.w("AndroidAlarmRinger", "$what に失敗した", e)
        }
    }

    private companion object {
        val RING_LIMIT = 5.minutes

        /** 休みと振動の長さ（ミリ秒）。 */
        val VIBRATION = longArrayOf(0, 500, 500)
        val ALARM_SOUND: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        // アラームのバイブだと伝えないと、裏にいるときに止められる。
        // AudioAttributes で伝える形は非推奨だが、Android 12 までは代わりがない
        @Suppress("DEPRECATION")
        fun Vibrator.vibrateAsAlarm() {
            val effect = VibrationEffect.createWaveform(VIBRATION, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
            } else {
                vibrate(effect, ALARM_SOUND)
            }
        }

        fun Context.vibrator(): Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            getSystemService(Vibrator::class.java)
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AlarmModule {
    @Binds
    abstract fun alarmRinger(ringer: AndroidAlarmRinger): AlarmRinger
}
