package io.github.koyatofu.astr.arch.caller

import io.github.koyatofu.astr.arch.remote.Remote
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch

/**
 * 状態を見てリモコンを押す、呼び出し元の土台。
 *
 * 見る状態と、そのとき押すボタンを [start] の中で [watch] に書くだけで使える。
 * Android の Service や BroadcastReceiver は、これを継承したクラスを中に持って動かす。
 *
 * @param scope SupervisorJob を持つアプリ全体のスコープ。1 つの見張りの失敗が他を巻き込まないようにする。
 * @param report 見張りの中で起きた例外の報告先。
 */
abstract class StateWatcher<R : Remote>(
    protected val remote: R,
    private val scope: CoroutineScope,
    private val report: (Throwable) -> Unit
) {
    abstract fun start()

    /**
     * [flow] の値が変わるたびに [onChange] を呼ぶ。1 回の失敗で見張りは止まらない。
     *
     * [flow] そのものが失敗したら、報告して、[RETRY_DELAY] の後に見直す。
     */
    protected fun <T> watch(flow: Flow<T>, onChange: suspend (T) -> Unit) {
        scope.launch {
            flow.retryWhen { cause, _ ->
                report(cause)
                delay(RETRY_DELAY)
                true
            }.distinctUntilChanged().collect { value ->
                try {
                    onChange(value)
                } catch (e: CancellationException) {
                    // 見張りが本当に止められたときだけ通す。それ以外は報告して見張りを続ける
                    currentCoroutineContext().ensureActive()
                    report(e)
                } catch (e: Exception) {
                    report(e)
                }
            }
        }
    }

    private companion object {
        val RETRY_DELAY = 10.seconds
    }
}
