package io.github.koyatofu.astr.entry

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.time.WakeScheduler
import io.github.koyatofu.astr.remote.EventRemote
import javax.inject.Inject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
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

    private companion object {
        val RETRY = 1.minutes
    }
}

/** 聞かないモードを見直す時刻になった。 */
@AndroidEntryPoint
class WakeReceiver : BroadcastReceiver() {
    @Inject lateinit var quiet: QuietSync

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) = finishLater(scope) { quiet.run() }
}

/** スマホが起動した、時計やタイムゾーンが変わった、アプリが更新された。どれも、頼んだアラームがずれるか消える。 */
@AndroidEntryPoint
class BootReceiver : BroadcastReceiver() {
    @Inject lateinit var quiet: QuietSync

    @Inject
    @ApplicationScope
    lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action in ACTIONS) finishLater(scope) { quiet.run() }
    }

    private companion object {
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED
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
