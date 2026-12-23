package io.github.koyatofu.astr.ui.settings

import io.github.koyatofu.astr.core.usage.MonthlyUsage
import io.github.koyatofu.astr.feature.profile.ApiKeyStatus

/** 設定の画面の状態。 */
data class SettingsUiState(
    /** 保存されている値を読み終えたか。読むまでは値の欄を出さない。 */
    val loaded: Boolean = false,
    /** 保存されている API キーの末尾 4 文字。なければ null で、入力欄を出す。 */
    val apiKeyTail: String? = null,
    val apiKeyStatus: ApiKeyStatus = ApiKeyStatus.NotChecked,
    /** 保存してある API キーが今も使えるかを、確かめている最中。 */
    val checkingSavedKey: Boolean = false,
    val voiceOutside: Boolean = false,
    /** API キーの入力欄の中身。保存できなかったときも消さない。 */
    val apiKeyInput: String = "",
    val apiKeyVisible: Boolean = false,
    /** API キーを確かめている最中。 */
    val checking: Boolean = false,
    /** 保存できたので、画面にクリップボードを空にしてほしい。空にしたら false に戻す。 */
    val clipboardClearRequested: Boolean = false,
    /** API キーを消す前の確認を出している。 */
    val confirmingClear: Boolean = false,
    /** 保存や読み込みが失敗した。 */
    val saveFailed: Boolean = false,
    val budgetInput: String = "",
    val rateInput: String = "",
    /** 範囲の外だったので保存しなかった欄。 */
    val rejectedFields: Set<NumberField> = emptySet(),
    /** 今月の使用量。読めるまでは null。 */
    val usage: MonthlyUsage? = null
) {
    /** 目安額に対する今月の使用量の割合（%）。目安額が 0 以下なら 0。 */
    val usagePercent: Int
        get() = usage?.takeIf { it.budgetYen > 0 }
            ?.let { (it.yen * PERCENT / it.budgetYen).toInt() } ?: 0

    private companion object {
        const val PERCENT = 100
    }
}

/** 数を入れる欄。 */
enum class NumberField { BUDGET, RATE }
