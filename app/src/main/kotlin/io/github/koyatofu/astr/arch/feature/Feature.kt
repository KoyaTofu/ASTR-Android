package io.github.koyatofu.astr.arch.feature

import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Receipt
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 機能の土台。
 *
 * 呼び出しを 1 つずつ処理し、状態を [changes] で公開する。
 * 仕事中に来た呼び出しは、[ConflictPolicy.waitTimeout] だけ待っても空かなければ断る。
 * 処理は下書き（[Draft]）の上で行い、「実行した」のときだけ本物の状態に反映する。
 * 状態 [S] は、中身で比べられる data class にする。
 */
abstract class Feature<S>(
    initial: S,
    private val clock: Clock,
    private val policy: ConflictPolicy = ConflictPolicy.Default
) {
    private val mutex = Mutex()
    private val _changes = MutableStateFlow(Change(initial, cause = null))

    /** 状態と、それを変えた Call。見張りはこれを見る。中身が変わったときだけ更新する。 */
    val changes: StateFlow<Change<S>> = _changes.asStateFlow()

    /** 今の状態。 */
    val state: S get() = _changes.value.state

    // 決まりの判定に使う、直近の「実行した」呼び出し。古い順
    private val recent = ArrayDeque<Call>()

    /** テスト用。振り返りに残っている呼び出しの件数。 */
    internal val recentCount: Int get() = recent.size

    /**
     * 呼び出しを 1 つ処理する。
     *
     * [body] の中で使ってよいのは、下書きと部品とデータだけ。リモコンや他の機能は呼ばない。
     */
    protected suspend fun <T> handle(
        call: Call,
        body: suspend Draft<S>.() -> Receipt<T>
    ): Receipt<T> {
        // 同じ機能の中から呼ぶと Mutex で止まるので、待たずに失敗を返す
        val holding = currentCoroutineContext()[Holding]?.features.orEmpty()
        if (this in holding) {
            return Receipt.Failed(IllegalStateException("機能の中から同じ機能を呼んだ: ${call.action}"))
        }
        var locked = false
        try {
            // 鍵を受け取った直後に時間切れになっても、鍵を持っていることを忘れない
            withTimeoutOrNull(policy.waitTimeout) {
                mutex.lock()
                locked = true
            }
            if (!locked) return Receipt.Rejected(BUSY)
            return withContext(Holding(holding + this)) { run(call, body) }
        } finally {
            if (locked) mutex.unlock()
        }
    }

    private suspend fun <T> run(call: Call, body: suspend Draft<S>.() -> Receipt<T>): Receipt<T> {
        forgetOld()
        policy.check(call, recent.toList())?.let { return it }
        val draft = Draft(_changes.value.state) { commit(it, call) }
        val receipt =
            try {
                withTimeout(policy.timeout) { draft.body() }
            } catch (e: CancellationException) {
                // 本当にキャンセルされたときだけ通す。自分の時間切れや、部品から漏れたものは失敗にする
                currentCoroutineContext().ensureActive()
                Receipt.Failed(e)
            } catch (e: Exception) {
                Receipt.Failed(e)
            }
        if (receipt is Receipt.Done) {
            commit(draft.state, call)
            while (recent.size >= policy.maxRecent) recent.removeFirst()
            recent.addLast(call)
        }
        return receipt
    }

    // 状態が本当に変わったときだけ知らせる
    private fun commit(state: S, call: Call) {
        if (state != _changes.value.state) _changes.value = Change(state, cause = call)
    }

    // 決まりの判定に要る時間の分だけ残す。件数の上限は追加するときに守る
    private fun forgetOld() {
        val limit = clock.now() - policy.window
        while (recent.isNotEmpty() && recent.first().at < limit) recent.removeFirst()
    }

    companion object {
        /** 前の仕事が終わらずに断るときの理由。 */
        const val BUSY = "実行中"
    }
}

/** 機能の状態と、それを変えた Call。初期状態では [cause] は null。 */
data class Change<S>(val state: S, val cause: Call?)

/** 処理中の下書き。「実行した」を返したときだけ、[state] が本物の状態になる。 */
class Draft<S> internal constructor(var state: S, private val commit: (S) -> Unit) {
    /**
     * 今の [state] を、処理が終わる前に本物の状態にする。この後に失敗しても残る。
     *
     * 待っている間の「確認中」や、失敗の原因を見せるときにだけ使う。
     * 「〇〇中」を出したら、どう終わっても finally で元に戻す。
     */
    fun publish() = commit(state)
}

/** 今どの機能を処理中かを、コルーチンに覚えさせておくもの。再入を見つけるのに使う。 */
private class Holding(val features: Set<Feature<*>>) : AbstractCoroutineContextElement(Holding) {
    companion object Key : CoroutineContext.Key<Holding>
}
