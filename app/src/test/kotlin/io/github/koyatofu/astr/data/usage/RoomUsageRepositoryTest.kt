package io.github.koyatofu.astr.data.usage

import io.github.koyatofu.astr.data.db.AstrDatabase
import io.github.koyatofu.astr.data.db.inMemoryDatabase
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoomUsageRepositoryTest {
    private lateinit var database: AstrDatabase
    private lateinit var repository: RoomUsageRepository

    @Before
    fun setUp() {
        database = inMemoryDatabase()
        repository = RoomUsageRepository(database.usageDao())
    }

    @After
    fun tearDown() {
        database.close()
    }

    private fun record(at: Instant, cost: Long) = UsageRecord(
        createdAt = at,
        purpose = UsagePurpose.CONVERSATION,
        model = "claude-haiku-5-5",
        tokens = TokenCounts(input = 1_000, output = 100, cacheWrite = 10, cacheRead = 500),
        costMicroUsd = cost
    )

    // region 合計

    /**
     * 番号：TEST-CONV-37
     * 確かめること：使用量の合計が、指定した時刻以後の分だけを数えること。
     * 成功の条件：指定の時刻より前の 1 件は数えず、ちょうどの時刻の 1 件は数え、回数と費用は 2 件の合計になる。
     */
    @Test
    fun observeTotal_countsOnlyRecordsSinceGivenTime() = runTest {
        val since = Instant.fromEpochSeconds(1_800_000_000)
        repository.add(record(since - 1.minutes, cost = 999)).getOrThrow()
        repository.add(record(since, cost = 120)).getOrThrow()
        repository.add(record(since + 1.minutes, cost = 30)).getOrThrow()

        val total = repository.observeTotal(since).first()

        assertEquals(UsageTotal(calls = 2, costMicroUsd = 150), total)
    }

    /**
     * 番号：TEST-CONV-37
     * 確かめること：使用量が 1 件もないときの合計が 0 になること。
     * 成功の条件：回数も費用も 0 になる。
     */
    @Test
    fun observeTotal_noRecords_isZero() = runTest {
        val total = repository.observeTotal(Instant.fromEpochSeconds(0)).first()

        assertEquals(UsageTotal(calls = 0, costMicroUsd = 0), total)
    }

    // endregion
}
