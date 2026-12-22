package io.github.koyatofu.astr.core.usage

import io.github.koyatofu.astr.data.settings.AstrSettings
import io.github.koyatofu.astr.data.settings.ModelPrice
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.usage.TokenCounts
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.data.usage.UsageRecord
import io.github.koyatofu.astr.data.usage.UsageRepository
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Provider
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

/**
 * 使用量を記録し、月ごとの合計を出す部品（C1-8）。状態は持たない。
 *
 * 費用は、呼んだ時点の設定の単価でドルで計算して残す。円は、見せるときにドル円レートで換算する。
 */
class UsageMeter @Inject constructor(
    private val usage: UsageRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
    private val zone: Provider<ZoneId>
) {
    /** AI の応答 1 回分を記録する。 */
    suspend fun record(purpose: UsagePurpose, model: String, tokens: TokenCounts): Result<Unit> {
        val price = settings.settings.first().price
        return usage.add(
            UsageRecord(
                createdAt = clock.now(),
                purpose = purpose,
                model = model,
                tokens = tokens,
                costMicroUsd = costMicroUsd(tokens, price)
            )
        )
    }

    /** 端末のタイムゾーンでの今月。 */
    fun currentMonth(): YearMonth = YearMonth.from(clock.now().toJavaInstant().atZone(zone.get()))

    /** [month] の 1 日 0 時（端末のタイムゾーン）以後の使用量の合計を流す。今月の表示に使う。 */
    fun observeMonth(month: YearMonth): Flow<MonthlyUsage> =
        combine(usage.observeTotal(startOf(month)), settings.settings) { total, current ->
            MonthlyUsage(
                month = month,
                calls = total.calls,
                costMicroUsd = total.costMicroUsd,
                yen = yenOf(total.costMicroUsd, current),
                budgetYen = current.monthlyBudgetYen
            )
        }

    private fun startOf(month: YearMonth): Instant =
        month.atDay(1).atStartOfDay(zone.get()).toInstant().toKotlinInstant()

    companion object {
        private const val PER_MILLION = 1_000_000L

        /** 100 万トークンあたりの単価から、100 万分の 1 ドル単位の費用を出す。端数は四捨五入。 */
        fun costMicroUsd(tokens: TokenCounts, price: ModelPrice): Long {
            val scaled = tokens.input * price.inputMicroUsd +
                tokens.output * price.outputMicroUsd +
                tokens.cacheWrite * price.cacheWriteMicroUsd +
                tokens.cacheRead * price.cacheReadMicroUsd
            return (scaled + PER_MILLION / 2) / PER_MILLION
        }

        /** 100 万分の 1 ドル単位の費用を、ドル円レートで円にする。端数は四捨五入。 */
        fun yenOf(costMicroUsd: Long, settings: AstrSettings): Long =
            (costMicroUsd * settings.usdJpyRate + PER_MILLION / 2) / PER_MILLION
    }
}

/** ひと月の使用量。円はドル円レートで換算した目安。 */
data class MonthlyUsage(
    val month: YearMonth,
    val calls: Int,
    val costMicroUsd: Long,
    val yen: Long,
    val budgetYen: Int
)
