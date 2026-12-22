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
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.settings.TwinColor
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.data.settings.TwinShape
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 双子の設定の機能（F-001〜F-014）。
 *
 * API キーを確かめてから保存する、消す、目安額とドル円レートを変える。
 * 状態には API キーの末尾 4 文字だけを持ち、API キーそのものは持たない。
 */
@Singleton
class TwinProfileFeature @Inject constructor(
    private val settings: SettingsRepository,
    private val llm: LlmClient,
    private val clock: Clock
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

    // region 双子のプロフィールと、はじめての設定

    /** クラウドへの送信に同意する（F-008）。 */
    suspend fun consent(call: Call): Receipt<Unit> = handle(call) {
        if (read().setup.consentedAt != null) return@handle Receipt.Rejected(ALREADY_CONSENTED)
        save { it.copy(setup = it.setup.copy(consentedAt = clock.now())) }
    }

    /** 双子の名前と象徴を決める（F-009）。空の名前は「なし」にする。 */
    suspend fun setTwin(
        call: Call,
        name: String,
        color: TwinColor,
        shape: TwinShape
    ): Receipt<Unit> = handle(call) {
        val trimmed = name.trim()
        if (trimmed.length > MAX_NAME) return@handle Receipt.Rejected("名前が長すぎる。$MAX_NAME 字まで")
        if (trimmed.any { it == '\n' || it == '\r' }) {
            return@handle Receipt.Rejected("名前に改行がある")
        }
        saveTwin { it.copy(name = trimmed.ifEmpty { null }, color = color, shape = shape) }
    }

    /** 話し方を変える（F-010）。渡された項目だけを変え、空の文字なら「なし」にする。 */
    suspend fun setSpeech(call: Call, change: SpeechChange): Receipt<Unit> = handle(call) {
        if (change == SpeechChange()) return@handle Receipt.Rejected("変えるものがない")
        val short = listOf(change.dialect, change.callMe)
        if (short.any { it != null && it.trim().length > MAX_NAME }) {
            return@handle Receipt.Rejected("長すぎる。$MAX_NAME 字まで")
        }
        if (change.replyNote.orEmpty().trim().length > MAX_NOTE) {
            return@handle Receipt.Rejected("長すぎる。$MAX_NOTE 字まで")
        }
        saveTwin {
            it.copy(
                politeness = change.politeness ?: it.politeness,
                dialect = change.dialect.orOld(it.dialect),
                callMe = change.callMe.orOld(it.callMe),
                replyNote = change.replyNote.orOld(it.replyNote)
            )
        }
    }

    // 渡されなければ前のまま。空なら「なし」
    private fun String?.orOld(old: String?): String? =
        if (this == null) old else trim().ifEmpty { null }

    /** 性格の質問に答える（F-011）。前の答えから作った性格の土台は消す。 */
    suspend fun answerPersonality(call: Call, answers: PersonalityAnswers): Receipt<Unit> =
        handle(call) {
            if (answers.isEmpty) return@handle Receipt.Rejected("答えがない")
            if (answers.all.any { it != null && it !in 0 until CHOICES }) {
                return@handle Receipt.Rejected("答えの値がおかしい")
            }
            if (read().twin.answers == answers) return@handle Receipt.Rejected(UNCHANGED)
            saveTwin { it.copy(answers = answers, personality = null) }
        }

    /** 性格の土台を保存する（F-012）。[basedOn] は、AI が読んだ答え。 */
    suspend fun savePersonality(
        call: Call,
        basedOn: PersonalityAnswers,
        text: String
    ): Receipt<Unit> = handle(call) {
        val body = text.trim()
        when {
            read().twin.answers != basedOn -> Receipt.Rejected("答えが変わった")
            body.isEmpty() -> Receipt.Rejected("文がない")
            body.length > MAX_PERSONALITY -> Receipt.Rejected("長すぎる。$MAX_PERSONALITY 字まで")
            else -> save { it.copy(twin = it.twin.copy(personality = body)) }
        }
    }

    /** はじめての設定を終える（F-013）。 */
    suspend fun finishSetup(call: Call): Receipt<Unit> = handle(call) {
        val setup = read().setup
        when {
            setup.consentedAt == null -> Receipt.Rejected("先に同意が要る")
            setup.doneAt != null -> Receipt.Rejected(SETUP_DONE)
            else -> save { it.copy(setup = it.setup.copy(doneAt = clock.now())) }
        }
    }

    /** 最初のあいさつを済ませる（F-014）。 */
    suspend fun finishIntroduction(call: Call): Receipt<Unit> = handle(call) {
        val setup = read().setup
        when {
            setup.doneAt == null -> Receipt.Rejected("先に設定を終える")
            setup.introducedAt != null -> Receipt.Rejected("もう済ませている")
            else -> save { it.copy(setup = it.setup.copy(introducedAt = clock.now())) }
        }
    }

    private suspend fun read(): AstrSettings = withTimeout(IO_LIMIT) { settings.settings.first() }

    private suspend fun save(change: (AstrSettings) -> AstrSettings): Receipt<Unit> {
        withTimeout(IO_LIMIT) { settings.update(change) }.getOrThrow()
        return Receipt.Done(Unit)
    }

    private suspend fun saveTwin(change: (TwinProfile) -> TwinProfile): Receipt<Unit> {
        val old = read().twin
        if (change(old) == old) return Receipt.Rejected(UNCHANGED)
        return save { it.copy(twin = change(it.twin)) }
    }

    // endregion

    /**
     * 既定の決まりから「同じ内容が続いたら断る」を外したもの。
     *
     * 設定は同じ値を何度書いても結果が変わらない。また、つながらずに確かめられなかった API キーを、
     * すぐにもう一度試せるようにしたい。
     * AI が変える話し方も、言えばすぐ戻せるので、利用者が変えた直後でも確かめない。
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

        const val UNCHANGED = "変わっていない"
        const val ALREADY_CONSENTED = "もう同意している"
        const val SETUP_DONE = "もう終えている"

        /** 名前、方言、自分の呼ばれ方の長さ。 */
        const val MAX_NAME = 20

        /** 返し方の好みの長さ。 */
        const val MAX_NOTE = 100
        const val MAX_PERSONALITY = 300

        /** 性格の質問 1 つの選択肢の数。 */
        const val CHOICES = 3

        /** 設定の読み書き 1 回の締め切り。 */
        private val IO_LIMIT = 2.seconds

        /** 画面に出す末尾の文字数。 */
        private const val TAIL_LENGTH = 4

        private fun tailOf(apiKey: String): String = apiKey.takeLast(TAIL_LENGTH)
    }
}

/** 話し方のうち、変えるもの。null の項目は変えず、空の文字の項目は「なし」にする。 */
data class SpeechChange(
    val politeness: Politeness? = null,
    val dialect: String? = null,
    val callMe: String? = null,
    val replyNote: String? = null
)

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
