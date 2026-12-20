package io.github.koyatofu.astr.data.usage

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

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
