package io.github.koyatofu.astr.core.ai

import kotlinx.coroutines.flow.Flow

/**
 * AI を呼ぶ部品。どの処理も例外を投げず、成功か理由つきの失敗を返す。
 *
 * 締め切りは呼ぶ側（会話の機能）が持つ。ここでは自動の再試行をしない。
 */
interface LlmClient {
    /** 返事を少しずつ受け取る。集めるのをやめると、呼び出しも止める。 */
    fun stream(apiKey: ApiKey, request: LlmRequest): Flow<LlmEvent>

    /** Models API でモデルの情報を読み、API キーが使えるかを確かめる。費用はかからない。 */
    suspend fun checkApiKey(apiKey: ApiKey, model: String): ApiKeyCheck
}
