package io.github.koyatofu.astr.arch

import io.github.koyatofu.astr.arch.feature.ConflictPolicy
import io.github.koyatofu.astr.arch.feature.Feature
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation

/** テスト用の状態。 */
data class CounterState(val count: Int = 0, val label: String = "")

/** テスト用の機能。数を数え、ラベルを付ける。 */
class CounterFeature(clock: Clock, policy: ConflictPolicy = ConflictPolicy.Default) :
    Feature<CounterState>(CounterState(), clock, policy) {
    suspend fun increment(call: Call): Receipt<Int> = handle(call) {
        state = state.copy(count = state.count + 1)
        Receipt.Done(state.count)
    }

    suspend fun setLabel(call: Call, label: String): Receipt<Unit> = handle(call) {
        state = state.copy(label = label)
        Receipt.Done(Unit)
    }

    /** 下書きを変えてから失敗する。 */
    suspend fun incrementThenThrow(call: Call): Receipt<Int> = handle(call) {
        state = state.copy(count = state.count + 1)
        error("途中で失敗")
    }

    /** 下書きを変えてから止まったままになる。 */
    suspend fun incrementThenHang(call: Call): Receipt<Int> = handle(call) {
        state = state.copy(count = state.count + 1)
        awaitCancellation()
    }

    /** 途中の状態を出してから止まり、[gate] が終わったら失敗する。 */
    suspend fun publishThenFail(call: Call, gate: CompletableDeferred<Unit>): Receipt<Int> =
        handle(call) {
            state = state.copy(label = "途中")
            publish()
            state = state.copy(count = 99)
            gate.await()
            Receipt.Failed(IllegalStateException("途中で失敗"))
        }

    /** [gate] が終わるまで鍵を持ち続ける。 */
    suspend fun incrementAfter(call: Call, gate: CompletableDeferred<Unit>): Receipt<Int> =
        handle(call) {
            gate.await()
            state = state.copy(count = state.count + 1)
            Receipt.Done(state.count)
        }

    /** 部品からキャンセルの例外が漏れてきた（キャンセル済みの Deferred を待った）ときの形。 */
    suspend fun leakCancellation(call: Call): Receipt<Int> = handle(call) {
        state = state.copy(count = state.count + 1)
        val cancelled = CompletableDeferred<Int>().apply { cancel() }
        Receipt.Done(cancelled.await())
    }

    /** 決まりを破って、処理の中から自分を呼ぶ。中の受付票をそのまま返す。 */
    suspend fun callSelf(call: Call): Receipt<Int> = handle(call) {
        increment(call.copy(action = "inner"))
    }
}

/** テスト用のリモコン。 */
class CounterRemote(
    private val feature: CounterFeature,
    caller: Caller,
    log: CallLog,
    clock: Clock
) : Remote(caller, log, clock) {
    suspend fun increment(cause: Call? = null): Receipt<Int> =
        press("counter.increment", cause = cause) { feature.increment(it) }

    suspend fun setLabel(label: String, cause: Call? = null): Receipt<Unit> =
        press("counter.set_label", label, cause) { feature.setLabel(it, label) }

    suspend fun leakCancellation(): Receipt<Int> =
        press("counter.leak") { throw CancellationException("部品から漏れた") }

    suspend fun explode(): Receipt<Int> = press("counter.explode") { error("リモコンの中で失敗") }
}
