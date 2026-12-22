package io.github.koyatofu.astr.data.usage

import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** テスト用の使用量。メモリに持つだけ。 */
class FakeUsageRepository : UsageRepository {
    private val rows = MutableStateFlow<List<UsageRecord>>(emptyList())

    /** 記録された使用量。古い順。 */
    val records: List<UsageRecord> get() = rows.value

    /** 書き込みにかかる時間。 */
    var writeDelay: Duration = Duration.ZERO

    override suspend fun add(record: UsageRecord): Result<Unit> {
        delay(writeDelay)
        rows.update { it + record }
        return Result.success(Unit)
    }

    override fun observeTotal(since: Instant): Flow<UsageTotal> = rows.map { list ->
        val counted = list.filter { it.createdAt >= since }
        UsageTotal(counted.size, counted.sumOf { it.costMicroUsd })
    }
}
