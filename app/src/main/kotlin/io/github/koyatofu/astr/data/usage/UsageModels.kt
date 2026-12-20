package io.github.koyatofu.astr.data.usage

import kotlin.time.Instant

/** AI を 1 回呼んだときの使用量。費用は呼んだ時点の単価で計算したもの。 */
data class UsageRecord(
    val createdAt: Instant,
    val purpose: UsagePurpose,
    val model: String,
    val tokens: TokenCounts,
    val costMicroUsd: Long
)

/** トークン数を種類別に持つ。 */
data class TokenCounts(
    val input: Long = 0,
    val output: Long = 0,
    val cacheWrite: Long = 0,
    val cacheRead: Long = 0
)

/**
 * AI を呼んだ用途。
 *
 * 値の名前を文字で DB に保存する。名前を変えるときは移行が要る。
 */
enum class UsagePurpose { CONVERSATION, SUMMARY, API_KEY_CHECK }

/**
 * ある時刻以後の使用量の合計。
 *
 * UsageDao.observeTotal の集計結果を受け取る。SQL の列の別名（`calls`、`costMicroUsd`）と、プロパティの名前を合わせる。
 */
data class UsageTotal(val calls: Int, val costMicroUsd: Long)
