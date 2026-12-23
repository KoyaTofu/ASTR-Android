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
import io.github.koyatofu.astr.data.settings.SettingsRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 保存してある API キーが、今も使えるかを確かめる機能（F-031）。
 *
 * 確かめる間はネットを待つ。設定のほかのボタンを待たせないよう、[TwinProfileFeature] と分ける。
 */
@Singleton
class SavedKeyFeature @Inject constructor(
    private val settings: SettingsRepository,
    private val llm: LlmClient,
    clock: Clock
) : Feature<SavedKeyState>(SavedKeyState(), clock, Policy) {

    /** 確かめて、結果を状態に載せる。使えないか確かめられないときは「失敗した」を返す。 */
    suspend fun check(call: Call): Receipt<Unit> = handle(call) {
        // 同意するまで、API キーの確認でも、外には何も送らない
        if (settings.settings.first().setup.consentedAt == null) {
            return@handle Receipt.Rejected("まだ同意していない")
        }
        val key = settings.readApiKey().getOrNull()
        if (key == null) {
            state = SavedKeyState()
            publish()
            return@handle Receipt.Rejected("API キーがない")
        }
        val tail = TwinProfileFeature.tailOf(key)
        try {
            state = SavedKeyState(tail, checking = true)
            publish()
            val failure = llm.problemOf(key, settings.settings.first().model)
            if (failure == null) {
                state = SavedKeyState(tail, status = ApiKeyStatus.Usable)
                Receipt.Done(Unit)
            } else {
                state = SavedKeyState(tail, status = ApiKeyStatus.Unusable(failure.cause))
                Receipt.Failed(ApiKeyUnusableException(failure.cause))
            }
        } finally {
            // 時間切れや例外でも、確認中のまま残さない
            state = state.copy(checking = false)
            publish()
        }
    }

    /** つながらなかった後に、すぐ確かめ直せるよう、同じ操作が続いても断らない。 */
    private object Policy : ConflictPolicy(timeout = 15.seconds) {
        override fun check(call: Call, recent: List<Call>): Receipt<Nothing>? = null
    }
}

/** 確かめている、または確かめた API キー。[tail] は末尾 4 文字で、キーそのものは持たない。 */
data class SavedKeyState(
    val tail: String? = null,
    val checking: Boolean = false,
    val status: ApiKeyStatus = ApiKeyStatus.NotChecked
)

private val CHECK_DEADLINE = 10.seconds

/** [apiKey] が使えれば null、使えないか確かめられなければその理由。 */
internal suspend fun LlmClient.problemOf(apiKey: String, model: String): LlmFailure? =
    when (val result = withTimeoutOrNull(CHECK_DEADLINE) { checkApiKey(ApiKey(apiKey), model) }) {
        ApiKeyCheck.Valid -> null
        is ApiKeyCheck.Invalid -> result.failure
        null -> LlmFailure(FailureCause.DEADLINE, "確認が $CHECK_DEADLINE で終わらない")
    }
