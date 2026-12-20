package io.github.koyatofu.astr.data.settings

import java.time.YearMonth
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * 設定の値。初期値は docs/specs/basic-conversation-data.md の 5 章のとおり。
 *
 * API キーは暗号化して別に持つので、ここには入れない。
 */
data class AstrSettings(
    val model: String = "claude-haiku-5-5",
    val price: ModelPrice = ModelPrice(),
    val dayBoundaryHour: Int = 4,
    val silenceTimeout: Duration = 10.seconds,
    val firstSentenceTimeout: Duration = 10.seconds,
    val sentenceGapTimeout: Duration = 10.seconds,
    val replyTimeout: Duration = 60.seconds,
    val maxTokensVoice: Int = 1_024,
    val maxTokensText: Int = 4_096,
    val rawTurns: Int = 20,
    val foldTurns: Int = 10,
    val monthlyBudgetYen: Int = 500,
    val yenPerUsd: Int = 150,
    val budgetNotice80YearMonth: YearMonth? = null,
    val budgetNotice100YearMonth: YearMonth? = null
)

/** 100 万トークンあたりの単価。100 万分の 1 ドル単位（0.10 ドルなら 100,000）。 */
data class ModelPrice(
    val inputMicroUsd: Long = 100_000,
    val outputMicroUsd: Long = 500_000,
    val cacheWriteMicroUsd: Long = 125_000,
    val cacheReadMicroUsd: Long = 10_000
)
