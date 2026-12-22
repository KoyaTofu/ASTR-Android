package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.ai.LlmTool
import javax.inject.Inject
import javax.inject.Singleton

/**
 * AI に渡す道具の一覧と、AI が選んだ道具から AI リモコンのボタンへの対応（C1-5）。
 *
 * 受付票は、AI が読める言葉にして返す。「会話を終える」（T-1）はボタンではないので、進行役が扱う。
 */
@Singleton
class AiToolbox @Inject constructor() {
    val tools: List<LlmTool> = emptyList()

    /** 道具を使い、結果の言葉を返す。知らない道具や、値がおかしいときも、言葉で返す。 */
    suspend fun run(call: LlmEvent.ToolCall): String = "その道具はない: ${call.name}"
}
