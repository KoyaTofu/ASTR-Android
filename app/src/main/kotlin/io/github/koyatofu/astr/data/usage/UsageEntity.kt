package io.github.koyatofu.astr.data.usage

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "usage", indices = [Index(value = ["created_at"])])
internal data class UsageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    val purpose: UsagePurpose,
    val model: String,
    @ColumnInfo(name = "input_tokens") val inputTokens: Long,
    @ColumnInfo(name = "output_tokens") val outputTokens: Long,
    @ColumnInfo(name = "cache_write_tokens") val cacheWriteTokens: Long,
    @ColumnInfo(name = "cache_read_tokens") val cacheReadTokens: Long,
    @ColumnInfo(name = "cost_micro_usd") val costMicroUsd: Long
)

@Dao
internal interface UsageDao {
    @Insert
    suspend fun insert(usage: UsageEntity)

    @Query(
        """
        SELECT COUNT(*) AS calls, COALESCE(SUM(cost_micro_usd), 0) AS costMicroUsd
        FROM usage WHERE created_at >= :since
        """
    )
    fun observeTotal(since: Instant): Flow<UsageTotal>
}
