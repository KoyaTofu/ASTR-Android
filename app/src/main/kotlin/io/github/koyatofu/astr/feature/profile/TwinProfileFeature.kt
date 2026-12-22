package io.github.koyatofu.astr.feature.profile

import io.github.koyatofu.astr.arch.feature.ConflictPolicy
import io.github.koyatofu.astr.arch.feature.Feature
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.ApiKey
import io.github.koyatofu.astr.core.ai.ApiKeyCheck
import io.github.koyatofu.astr.core.ai.LlmClient
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.settings.AstrSettings
import io.github.koyatofu.astr.data.settings.SettingsRepository
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 双子の設定の機能（UC2-7、UC2-8 のうち基本の会話で使う部分）。
 *
 * API キーを確かめてから保存する、消す、目安額とドル円レートを変える。
 * 状態には API キーの末尾 4 文字だけを持ち、API キーそのものは持たない。
 */
@Singleton
class TwinProfileFeature @Inject constructor(
    private val settings: SettingsRepository,
    private val llm: LlmClient,
    clock: Clock
) : Feature<TwinProfileState>(TwinProfileState(), clock, Policy) {

    /**
     * 保存されている値を読み直して、状態に載せる。設定の画面を開いたときに呼ぶ。
     *
     * API キーが読めない（復号できないなど）ときは、保存されていないものとして扱う。
     * 設定が壊れたときは API キーを入れ直してもらう、というデータの仕様に合わせる。
     */
    suspend fun load(call: Call): Receipt<Unit> = handle(call) {
        val current = settings.settings.first()
        val apiKey = settings.readApiKey().getOrNull()
        state = state.copy(
            loaded = true,
            apiKeyTail = apiKey?.let(::tailOf),
            apiKeyCheck = ApiKeyStatus.NotChecked,
            monthlyBudgetYen = current.monthlyBudgetYen,
            usdJpyRate = current.usdJpyRate
        )
        Receipt.Done(Unit)
    }

    /**
     * API キーを確かめ、使えたときだけ保存する（F-001）。
     *
     * 使えない、または確かめられないときは保存せず、理由を状態に載せて「失敗した」を返す。
     * 保存済みの API キーがあれば断る。先に消してもらう。
     */
    suspend fun saveApiKey(call: Call, apiKey: ApiKey): Receipt<Unit> = handle(call) {
        val trimmed = apiKey.value.trim()
        if (trimmed.isEmpty()) return@handle Receipt.Rejected("API キーが空")
        // 復号できないものは、保存していないものとして扱う
        val stored = settings.readApiKey().getOrNull()
        if (stored != null) {
            state = state.copy(apiKeyTail = tailOf(stored))
            publish()
            return@handle Receipt.Rejected("先に保存済みの API キーを消す")
        }
        try {
            state = state.copy(
                apiKeyTail = null,
                checkingApiKey = true,
                apiKeyCheck = ApiKeyStatus.NotChecked
            )
            publish()
            val failure = check(trimmed)
            if (failure != null) {
                state = state.copy(apiKeyCheck = ApiKeyStatus.Unusable(failure.cause))
                return@handle Receipt.Failed(ApiKeyUnusableException(failure.cause))
            }
            settings.saveApiKey(trimmed).getOrElse { return@handle Receipt.Failed(it) }
            state = state.copy(apiKeyTail = tailOf(trimmed), apiKeyCheck = ApiKeyStatus.Usable)
            Receipt.Done(Unit)
        } finally {
            // 時間切れや例外でも、確認中のまま残さない
            state = state.copy(checkingApiKey = false)
            publish()
        }
    }

    // 使えれば null、使えないか確かめられなければその理由
    private suspend fun check(apiKey: String): LlmFailure? {
        val model = settings.settings.first().model
        val result = withTimeoutOrNull(CHECK_DEADLINE) { llm.checkApiKey(ApiKey(apiKey), model) }
        return when (result) {
            ApiKeyCheck.Valid -> null
            is ApiKeyCheck.Invalid -> result.failure
            null -> LlmFailure(FailureCause.DEADLINE, "確認が $CHECK_DEADLINE で終わらない")
        }
    }

    suspend fun clearApiKey(call: Call): Receipt<Unit> = handle(call) {
        settings.clearApiKey().getOrElse { return@handle Receipt.Failed(it) }
        state = state.copy(apiKeyTail = null, apiKeyCheck = ApiKeyStatus.NotChecked)
        Receipt.Done(Unit)
    }

    /** 月の目安額（円）を変える。1 円から [MAX_BUDGET_YEN] 円まで。 */
    suspend fun setMonthlyBudget(call: Call, yen: Int): Receipt<Unit> = handle(call) {
        if (yen !in 1..MAX_BUDGET_YEN) return@handle Receipt.Rejected("目安額が範囲の外: $yen")
        settings.update { it.copy(monthlyBudgetYen = yen) }
            .getOrElse { return@handle Receipt.Failed(it) }
        state = state.copy(monthlyBudgetYen = yen)
        Receipt.Done(Unit)
    }

    /**
     * 今月の費用が目安額の [percent]%（80 か 100）に届いたことを知らせる（F-006）。
     *
     * 同じ月に同じ割合は 1 回だけ。100% を知らせたら、80% も済んだことにする。
     */
    suspend fun showBudgetNotice(call: Call, month: YearMonth, percent: Int): Receipt<Unit> =
        handle(call) {
            val level = BudgetNotice.entries.find { it.percent == percent }
                ?: return@handle Receipt.Rejected("割合の値がおかしい: $percent")
            if (level.shownIn(settings.settings.first()) == month) {
                return@handle Receipt.Rejected("今月はもう知らせた")
            }
            settings.update {
                it.copy(
                    budgetNotice80YearMonth = month,
                    budgetNotice100YearMonth =
                        if (level == BudgetNotice.FULL) month else it.budgetNotice100YearMonth
                )
            }.getOrElse { return@handle Receipt.Failed(it) }
            state = state.copy(budgetNotice = level)
            Receipt.Done(Unit)
        }

    /** 目安額の知らせを閉じる（F-007）。 */
    suspend fun dismissBudgetNotice(call: Call): Receipt<Unit> = handle(call) {
        state = state.copy(budgetNotice = null)
        Receipt.Done(Unit)
    }

    /** ドル円レート（1 ドルあたりの円）を変える。1 から [MAX_USD_JPY_RATE] まで。 */
    suspend fun setUsdJpyRate(call: Call, rate: Int): Receipt<Unit> = handle(call) {
        if (rate !in 1..MAX_USD_JPY_RATE) return@handle Receipt.Rejected("ドル円レートが範囲の外: $rate")
        settings.update { it.copy(usdJpyRate = rate) }
            .getOrElse { return@handle Receipt.Failed(it) }
        state = state.copy(usdJpyRate = rate)
        Receipt.Done(Unit)
    }

    /**
     * 既定の決まりから「同じ内容が続いたら断る」を外したもの。
     *
     * 設定は同じ値を何度書いても結果が変わらない。また、つながらずに確かめられなかった API キーを、
     * すぐにもう一度試せるようにしたい。AI はこの機能を呼ばないので、ほかの決まりも要らない。
     * API キーの確認がネットを待つので、時間の上限は既定より長くする。確認の後に保存する分の余裕も入れる。
     */
    private object Policy : ConflictPolicy(timeout = 15.seconds) {
        override fun check(call: Call, recent: List<Call>): Receipt<Nothing>? = null
    }

    companion object {
        /** API キーの確認を待つ時間。過ぎたら「つながらない」として扱う。 */
        val CHECK_DEADLINE: Duration = 10.seconds

        const val MAX_BUDGET_YEN = 1_000_000
        const val MAX_USD_JPY_RATE = 10_000

        /** 画面に出す末尾の文字数。 */
        private const val TAIL_LENGTH = 4

        private fun tailOf(apiKey: String): String = apiKey.takeLast(TAIL_LENGTH)
    }
}

/** 設定の画面に出す状態。値の初期値は [AstrSettings] と同じ。 */
data class TwinProfileState(
    /** 保存されている値を一度でも読んだか。読むまでは画面に値を出さない。 */
    val loaded: Boolean = false,
    /** 保存されている API キーの末尾 4 文字。保存されていなければ null。 */
    val apiKeyTail: String? = null,
    /** API キーが使えるかを、Anthropic に確かめている最中か。 */
    val checkingApiKey: Boolean = false,
    val apiKeyCheck: ApiKeyStatus = ApiKeyStatus.NotChecked,
    val monthlyBudgetYen: Int = AstrSettings().monthlyBudgetYen,
    val usdJpyRate: Int = AstrSettings().usdJpyRate,
    /** 出している目安額の知らせ。 */
    val budgetNotice: BudgetNotice? = null
)

/** 目安額の知らせ。[percent] に届いたら、月に 1 回だけ出す。 */
enum class BudgetNotice(val percent: Int) {
    NEAR(80),
    FULL(100);

    /** この割合を最後に知らせた年月。 */
    fun shownIn(settings: AstrSettings): YearMonth? = when (this) {
        NEAR -> settings.budgetNotice80YearMonth
        FULL -> settings.budgetNotice100YearMonth
    }
}

/** API キーが使えない、または確かめられなかった。API キーそのものは入れない。 */
class ApiKeyUnusableException(val reason: FailureCause) :
    Exception("API キーを使えると確かめられなかった: $reason")

/** 直前に入れた API キーを確かめた結果。 */
sealed interface ApiKeyStatus {
    /** この画面ではまだ確かめていない。 */
    data object NotChecked : ApiKeyStatus

    /** 使えたので保存した。 */
    data object Usable : ApiKeyStatus

    /** 使えなかったので保存していない。[cause] は理由。 */
    data class Unusable(val cause: FailureCause) : ApiKeyStatus
}
