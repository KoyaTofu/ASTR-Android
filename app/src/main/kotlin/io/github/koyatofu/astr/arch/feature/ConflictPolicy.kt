package io.github.koyatofu.astr.arch.feature

import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * 呼び出しがぶつかったときの決まりと、機能ごとの上限。
 *
 * 既定の決まりは全体の設計の 5 章のとおり。
 * 1. 後から来た呼び出しが勝つ（何もしなければそうなる）。
 * 2. ユーザーが直前に操作したものを AI が逆に変えようとしたら「確認が要る」を返す。
 * 3. 同じ呼び出し元の種類から同じ内容が続いたら、1 回だけ実行する（2 回目は断る）。
 *
 * 機能ごとに値を変えるときはコンストラクタに渡し、決まりそのものを変えるときは [check] を上書きする。
 *
 * @param window 決まりの判定で振り返る時間。
 * @param maxRecent 振り返る呼び出しの件数の上限。
 * @param timeout 1 回の処理の時間の上限。
 * @param waitTimeout 前の仕事が終わるのを待つ時間の上限。過ぎたら断る。
 * @param reverses 後の呼び出しが、前の呼び出しを逆に変えるかどうか。
 *   既定では、同じ操作を違う入力で呼んだものだけを「逆に変える」とみなす。
 *   開始と終了のように別の操作で逆に変えるもの（例：`quiet_mode.start` と `quiet_mode.stop`）は
 *   既定では見つけられないので、各機能の仕様で決めて渡す。
 */
open class ConflictPolicy(
    val window: Duration = 5.minutes,
    val maxRecent: Int = 32,
    val timeout: Duration = 5.seconds,
    val waitTimeout: Duration = 1.seconds,
    private val reverses: (later: Call, earlier: Call) -> Boolean = { later, earlier ->
        later.action == earlier.action && later.input != earlier.input
    }
) {
    init {
        require(maxRecent > 0) { "maxRecent must be positive: $maxRecent" }
        require(window.isPositive()) { "window must be positive: $window" }
        require(timeout.isPositive()) { "timeout must be positive: $timeout" }
        require(waitTimeout.isPositive()) { "waitTimeout must be positive: $waitTimeout" }
    }

    /**
     * 実行してよければ null を、止めるならその受付票を返す。
     *
     * @param recent 振り返る範囲の「実行した」呼び出し。古い順。
     */
    open fun check(call: Call, recent: List<Call>): Receipt<Nothing>? {
        val last = recent.lastOrNull()
        if (last != null && last.caller == call.caller && last.action == call.action &&
            last.input == call.input
        ) {
            return Receipt.Rejected("同じ呼び出しが続いたので 1 回だけ実行した")
        }
        if (call.caller == Caller.Ai &&
            recent.any { it.caller == Caller.User && reverses(call, it) }
        ) {
            return Receipt.NeedsConfirmation("ユーザーが直前に操作したものを変える")
        }
        return null
    }

    companion object {
        val Default = ConflictPolicy()
    }
}
