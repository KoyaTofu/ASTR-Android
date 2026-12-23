package io.github.koyatofu.astr.data

import android.database.SQLException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/**
 * 保存や読み出しを行い、成功か理由つきの失敗を返す。
 *
 * 端末の保存先が失敗したら、少し待って 2 回までやり直す。一度の失敗で、利用者にやり直しを頼まないため。
 * キャンセルだけは失敗に変えずに通す。止めたい処理が止まらなくなるため。
 */
internal suspend fun <T> dataCatching(block: suspend () -> T): Result<T> {
    var result = attempt(block)
    repeat(RETRIES) {
        // 値がおかしいなど、やり直しても変わらない失敗は、そのまま返す
        if (result.exceptionOrNull().let {
                it !is IOException && it !is SQLException
            }
        ) {
            return result
        }
        delay(RETRY_GAP)
        result = attempt(block)
    }
    return result
}

private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

private const val RETRIES = 2
private val RETRY_GAP = 200.milliseconds
