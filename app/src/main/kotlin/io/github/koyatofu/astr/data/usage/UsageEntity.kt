package io.github.koyatofu.astr.data.usage

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlin.time.Instant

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
