package io.github.koyatofu.astr.core.usage

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.data.settings.AstrSettings
import io.github.koyatofu.astr.data.settings.ModelPrice
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.usage.TokenCounts
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.data.usage.UsageRecord
import io.github.koyatofu.astr.data.usage.UsageRepository
import io.github.koyatofu.astr.data.usage.UsageTotal
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.time.Instant
import kotlin.time.toKotlinInstant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class UsageMeterTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private val clock = FakeClock(at(2026, 12, 20, 9))
    private val usage = FakeUsageRepository()
    private val settings = FakeSettingsRepository()
    private val meter = UsageMeter(usage, settings, clock, zone)

    private fun at(year: Int, month: Int, day: Int, hour: Int): Instant =
        ZonedDateTime.of(year, month, day, hour, 0, 0, 0, zone).toInstant().toKotlinInstant()

    // region 記録と合計

    /**
     * 番号：TEST-CONV-23
     * 確かめること：使用量が種類別に、呼んだときの単価で計算した費用つきで記録されること。
     * 成功の条件：4 種類のトークン数と用途が残り、費用は単価から計算した値（四捨五入）になる。
     */
    @Test
    fun record_savesTokensPurposeAndCost() = runTest {
        val tokens =
            TokenCounts(input = 1_000, output = 200, cacheWrite = 2_000, cacheRead = 30_000)

        meter.record(UsagePurpose.CONVERSATION, "claude-haiku-5-5", tokens).getOrThrow()

        val saved = usage.records.single()
        assertEquals(tokens, saved.tokens)
        assertEquals(UsagePurpose.CONVERSATION, saved.purpose)
        // 100 万トークンあたり 0.10、0.50、0.125、0.01 ドルなので、合計 0.00075 ドル（750 マイクロドル）
        assertEquals(750L, saved.costMicroUsd)
    }

    /**
     * 番号：TEST-CONV-23
     * 確かめること：今月の合計の回数と費用、ドル円レートで換算した円の目安が出ること。
     * 成功の条件：2 回で 3,000,000 マイクロドルなら、150 円/ドルで 450 円になる。
     */
    @Test
    fun observeMonth_sumsCallsCostAndYen() = runTest {
        usage.records += record(at(2026, 12, 1, 0), 1_000_000)
        usage.records += record(at(2026, 12, 20, 8), 2_000_000)

        val month = meter.observeMonth(meter.currentMonth()).first()

        assertEquals(MonthlyUsage(YearMonth.of(2026, 12), 2, 3_000_000, 450, 500), month)
    }

    /**
     * 番号：TEST-CONV-23
     * 確かめること：月が変わると、端末のタイムゾーンの 1 日 0 時から 0 で数え直すこと。
     * 成功の条件：日本時間の 1 月 1 日 0 時の後は今月が 1 月になり、12 月 31 日 23 時の分は数えない。
     */
    @Test
    fun newMonth_startsFromZeroAtLocalMidnight() = runTest {
        usage.records += record(at(2026, 12, 31, 23), 1_000_000)
        clock.now = at(2027, 1, 1, 0)

        val month = meter.observeMonth(meter.currentMonth()).first()

        assertEquals(YearMonth.of(2027, 1), month.month)
        assertEquals(0, month.calls)
        assertEquals(0L, month.yen)
    }

    // endregion

    private fun record(at: Instant, cost: Long) =
        UsageRecord(at, UsagePurpose.CONVERSATION, "claude-haiku-5-5", TokenCounts(), cost)

    private class FakeUsageRepository : UsageRepository {
        val records = mutableListOf<UsageRecord>()

        override suspend fun add(record: UsageRecord): Result<Unit> {
            records += record
            return Result.success(Unit)
        }

        override fun observeTotal(since: Instant): Flow<UsageTotal> = MutableStateFlow(records)
            .map { list ->
                val counted = list.filter { it.createdAt >= since }
                UsageTotal(counted.size, counted.sumOf { it.costMicroUsd })
            }
    }

    private class FakeSettingsRepository : SettingsRepository {
        override val settings = MutableStateFlow(AstrSettings(price = ModelPrice()))
        override val hasApiKey = MutableStateFlow(false)

        override suspend fun update(transform: (AstrSettings) -> AstrSettings): Result<Unit> {
            settings.value = transform(settings.value)
            return Result.success(Unit)
        }

        override suspend fun readApiKey(): Result<String?> = Result.success(null)

        override suspend fun saveApiKey(apiKey: String): Result<Unit> = Result.success(Unit)

        override suspend fun clearApiKey(): Result<Unit> = Result.success(Unit)
    }
}
