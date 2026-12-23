package io.github.koyatofu.astr.data.quiet

import java.io.IOException
import kotlinx.coroutines.awaitCancellation

/** メモリの上の、聞かないモードの状態。 */
class FakeQuietStatusRepository : QuietStatusRepository {
    var saved: QuietStatus? = null
    var failReads = false
    var hangReads = false
    var failWrites = false

    /** 残りこの回数だけ、保存に失敗する。 */
    var failNextWrites = 0

    override suspend fun read(): Result<QuietStatus?> {
        if (hangReads) awaitCancellation()
        return if (failReads) Result.failure(IOException("読めない")) else Result.success(saved)
    }

    override suspend fun save(status: QuietStatus): Result<Unit> {
        if (failNextWrites > 0) {
            failNextWrites--
            return Result.failure(IOException("書けない"))
        }
        if (failWrites) return Result.failure(IOException("書けない"))
        saved = status
        return Result.success(Unit)
    }
}
