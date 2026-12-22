package io.github.koyatofu.astr.core.ai

import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** テスト用の AI。API キーの確認の結果と待ち時間を決めておける。返事は [replies] に順に入れておく。 */
class FakeLlmClient : LlmClient {
    var result: ApiKeyCheck = ApiKeyCheck.Valid
    var delay: Duration = Duration.ZERO
    val checkedKeys = mutableListOf<ApiKey>()

    /** 呼ばれるごとに 1 つずつ使う返事。なくなったら、何も流さずに終わる。 */
    val replies = ArrayDeque<Flow<LlmEvent>>()

    /** 頼まれた中身。古い順。 */
    val requests = mutableListOf<LlmRequest>()

    override fun stream(apiKey: ApiKey, request: LlmRequest): Flow<LlmEvent> {
        requests += request
        return replies.removeFirstOrNull() ?: emptyFlow()
    }

    override suspend fun checkApiKey(apiKey: ApiKey, model: String): ApiKeyCheck {
        checkedKeys += apiKey
        delay(delay)
        return result
    }
}
