package io.github.koyatofu.astr.entry

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.alarm.AlarmRinger
import io.github.koyatofu.astr.core.time.WakeScheduler
import io.github.koyatofu.astr.remote.EventRemote
import javax.inject.Inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 頼んだ時刻や端末の出来事で起こされて、聞かないモードを今の時刻に合わせる。 */
class QuietSync @Inject constructor(
    private val remote: EventRemote,
    private val waker: WakeScheduler,
    private val clock: Clock
) {
    /** 断られたか、失敗したか、[RECEIVER_LIMIT] までに終わらなければ、1 分後にもう一度起こしてもらう。 */
    suspend fun run() {
        val receipt = withTimeoutOrNull(RECEIVER_LIMIT) { remote.syncQuietMode() }
        if (receipt !is Receipt.Done) waker.wakeQuietAt(clock.now() + RETRY)
    }
}

/** 頼んだ時刻や端末の出来事で起こされて、タイマーを今の時刻に合わせる。 */
class TimerSync @Inject constructor(
    private val remote: EventRemote,
    private val ringer: AlarmRinger,
    private val waker: WakeScheduler,
    private val clock: Clock
) {
    /** 断られたか、失敗したか、[RECEIVER_LIMIT] までに終わらなければ、1 分後にもう一度起こしてもらう。 */
    suspend fun run() {
        val receipt = withTimeoutOrNull(RECEIVER_LIMIT) { remote.syncTimers() }
        if (receipt !is Receipt.Done) waker.wakeTimerSyncAt(clock.now() + RETRY)
    }

    /** タイマーの時刻になった。機能もデータベースも待たずに、まず鳴らす。 */
    suspend fun ringAndRun() {
        ringer.ring()
        run()
    }
}

/** 聞かないモードを見直す時刻か、タイマーをもう一度合わせる時刻になった。 */
@AndroidEntryPoint
class WakeReceiver : BroadcastReceiver() {
    @Inject lateinit var quiet: QuietSync

    @Inject lateinit var timers: TimerSync

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) = finishLater(scope) {
        if (intent.action == ACTION_TIMERS) timers.run() else quiet.run()
    }

    companion object {
        const val ACTION_TIMERS = "io.github.koyatofu.astr.SYNC_TIMERS"
    }
}

/** タイマーの時刻になった。 */
@AndroidEntryPoint
class TimerReceiver : BroadcastReceiver() {
    @Inject lateinit var timers: TimerSync

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) =
        finishLater(scope) { timers.ringAndRun() }
}

/** 鳴っている通知の「止める」が押された。 */
@AndroidEntryPoint
class RingActionReceiver : BroadcastReceiver() {
    @Inject lateinit var remote: EventRemote

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) = finishLater(scope) {
        withTimeoutOrNull(RECEIVER_LIMIT) { remote.stopTimer() }
    }
}

/** スマホが起動した、時計やタイムゾーンが変わった、アプリが更新された、正確な時刻の権限が付いた。どれも、頼んだアラームがずれるか消える。 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var quiet: QuietSync

    @Inject lateinit var timers: TimerSync

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        finishLater(scope) {
            coroutineScope {
                launch { quiet.run() }
                launch { timers.run() }
            }
        }
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            EXACT_ALARM_ALLOWED
        )
    }
}

/** 通知の「解除」が押された。断られても、押し直さない。 */
@AndroidEntryPoint
class QuietActionReceiver : BroadcastReceiver() {
    @Inject lateinit var remote: EventRemote

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) = finishLater(scope) {
        withTimeoutOrNull(RECEIVER_LIMIT) { remote.releaseQuietMode() }
    }
}

/** 受信口は 10 秒ほどで OS に止められるので、その前に終える。 */
private val RECEIVER_LIMIT = 9.seconds

private val RETRY = 1.minutes

/** 「アラームとリマインダー」の権限が付いた。Android 12 からの合図なので、名前で書く。 */
private const val EXACT_ALARM_ALLOWED =
    "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"

private fun BroadcastReceiver.finishLater(scope: CoroutineScope, work: suspend () -> Unit) {
    val pending = goAsync()
    scope.launch {
        try {
            work()
        } finally {
            pending.finish()
        }
    }
}
