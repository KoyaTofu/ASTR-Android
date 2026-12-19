package io.github.koyatofu.astr.arch.remote

import kotlin.time.Instant

/**
 * 呼び出し 1 回分。
 *
 * [input] は記録と重複の判定にだけ使う。機能には型の付いた値を別に渡す。
 * [cause] は、見張りが押したときのきっかけになった Call。連鎖の深さを数えるのに使う。
 */
data class Call(
    val caller: Caller,
    val action: String,
    val input: Any?,
    val at: Instant,
    val cause: Call? = null
) {
    /** きっかけをたどった深さ。ユーザーや AI が直接押したものは 0。 */
    val depth: Int = (cause?.depth ?: -1) + 1
}
