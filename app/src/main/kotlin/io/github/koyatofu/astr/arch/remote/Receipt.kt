package io.github.koyatofu.astr.arch.remote

/** 受付票。呼んだ相手にはこれだけを返し、それ以外は状態で知らせる。 */
sealed interface Receipt<out T> {
    /** 実行した。 */
    data class Done<out T>(val value: T) : Receipt<T>

    /** 断った。決まりに合わない、重複した、連鎖が深すぎる、など。 */
    data class Rejected(val reason: String) : Receipt<Nothing>

    /** 実行する前に、ユーザーの確認が要る。 */
    data class NeedsConfirmation(val reason: String) : Receipt<Nothing>

    /** 実行しようとして失敗した。状態は変わっていない。 */
    data class Failed(val cause: Throwable) : Receipt<Nothing>
}
