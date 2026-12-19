package io.github.koyatofu.astr.arch.remote

import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * リモコンの土台。
 *
 * 具体的なリモコンのボタンは、必ず [press] を通して機能を呼ぶ。
 * 呼び出し元の種類と記録はここで必ず付き、機能で何が起きても受付票を返して記録する。
 */
abstract class Remote(
    private val caller: Caller,
    private val log: CallLog,
    private val clock: Clock
) {
    protected suspend fun <T> press(
        action: String,
        input: Any? = null,
        cause: Call? = null,
        send: suspend (Call) -> Receipt<T>
    ): Receipt<T> {
        val call = Call(caller, action, input, clock.now(), cause)
        val receipt =
            if (call.depth > MAX_CHAIN) {
                Receipt.Rejected("連鎖が深すぎる（深さ ${call.depth}）")
            } else {
                try {
                    send(call)
                } catch (e: CancellationException) {
                    // 本当にキャンセルされたときだけ通す。部品から漏れたものは失敗にする
                    currentCoroutineContext().ensureActive()
                    Receipt.Failed(e)
                } catch (e: Exception) {
                    Receipt.Failed(e)
                }
            }
        log.record(call, receipt)
        return receipt
    }

    companion object {
        /** 見張りによる連鎖の深さの上限。アプリ全体で 1 つ。 */
        const val MAX_CHAIN = 3
    }
}
