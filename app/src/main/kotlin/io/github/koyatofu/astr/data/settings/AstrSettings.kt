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
    val listenSilenceTimeout: Duration = 10.seconds,
    val replyFirstSentenceTimeout: Duration = 10.seconds,
    val replySentenceGapTimeout: Duration = 10.seconds,
    val replyTimeout: Duration = 60.seconds,
    val replyMaxTokensVoice: Int = 1_024,
    val replyMaxTokensText: Int = 4_096,
    val recentHistoryTurns: Int = 20,
    val summaryBatchTurns: Int = 10,
    val monthlyBudgetYen: Int = 500,
    val usdJpyRate: Int = 150,
    val budgetNotice80YearMonth: YearMonth? = null,
    val budgetNotice100YearMonth: YearMonth? = null,
    val twin: TwinProfile = TwinProfile(),
    val setup: SetupProgress = SetupProgress(),
    val voiceOutside: VoiceOutside = VoiceOutside.NOT_ASKED
)

/** 端末の中だけで声を文字にできないとき、声を端末の外に送ってよいか。値の名前を文字で保存する。 */
enum class VoiceOutside { NOT_ASKED, ALLOWED, DENIED }

/** 100 万トークンあたりの単価。100 万分の 1 ドル単位（0.10 ドルなら 100,000）。 */
data class ModelPrice(
    val inputMicroUsd: Long = 100_000,
    val outputMicroUsd: Long = 500_000,
    val cacheWriteMicroUsd: Long = 125_000,
    val cacheReadMicroUsd: Long = 10_000
)
