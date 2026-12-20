package io.github.koyatofu.astr.data

import kotlin.coroutines.cancellation.CancellationException

/**
 * 保存や読み出しを行い、成功か理由つきの失敗を返す。
 *
 * キャンセルだけは失敗に変えずに通す。止めたい処理が止まらなくなるため。
 */
internal suspend inline fun <T> dataCatching(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
