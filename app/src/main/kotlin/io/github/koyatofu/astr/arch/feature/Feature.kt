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
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * 機能の土台。
 *
 * 呼び出しを 1 つずつ処理し、状態を [changes] で公開する。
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
        return mutex.withLock {
            withContext(Holding(holding + this)) {
                forgetOld()
                val rejected = policy.check(call, recent.toList())
                if (rejected != null) return@withContext rejected
                val draft = Draft(_changes.value.state)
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
                    // 状態が本当に変わったときだけ知らせる
                    if (draft.state != _changes.value.state) {
                        _changes.value = Change(draft.state, cause = call)
                    }
                    while (recent.size >= policy.maxRecent) recent.removeFirst()
                    recent.addLast(call)
                }
                receipt
            }
        }
    }

    // 決まりの判定に要る時間の分だけ残す。件数の上限は追加するときに守る
    private fun forgetOld() {
        val limit = clock.now() - policy.window
        while (recent.isNotEmpty() && recent.first().at < limit) recent.removeFirst()
    }
}

/** 機能の状態と、それを変えた Call。初期状態では [cause] は null。 */
data class Change<S>(val state: S, val cause: Call?)

/** 処理中の下書き。「実行した」を返したときだけ、[state] が本物の状態になる。 */
class Draft<S> internal constructor(var state: S)

/** 今どの機能を処理中かを、コルーチンに覚えさせておくもの。再入を見つけるのに使う。 */
private class Holding(val features: Set<Feature<*>>) : AbstractCoroutineContextElement(Holding) {
    companion object Key : CoroutineContext.Key<Holding>
}
