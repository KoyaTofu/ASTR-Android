package io.github.koyatofu.astr.data.usage

import io.github.koyatofu.astr.arch.data.Repository
import io.github.koyatofu.astr.data.dataCatching
import javax.inject.Inject
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/** AI を呼ぶごとの使用量。 */
interface UsageRepository : Repository {
    suspend fun add(record: UsageRecord): Result<Unit>

    /** [since] 以後の使用量の合計を流す。 */
    fun observeTotal(since: Instant): Flow<UsageTotal>
}

/** 端末のデータベースに置く使用量。 */
internal class RoomUsageRepository @Inject constructor(private val dao: UsageDao) :
    UsageRepository {
    override suspend fun add(record: UsageRecord): Result<Unit> = dataCatching {
        dao.insert(
            UsageEntity(
                createdAt = record.createdAt,
                purpose = record.purpose,
                model = record.model,
                inputTokens = record.tokens.input,
                outputTokens = record.tokens.output,
                cacheWriteTokens = record.tokens.cacheWrite,
                cacheReadTokens = record.tokens.cacheRead,
                costMicroUsd = record.costMicroUsd
            )
        )
    }

    override fun observeTotal(since: Instant): Flow<UsageTotal> = dao.observeTotal(since)
}
