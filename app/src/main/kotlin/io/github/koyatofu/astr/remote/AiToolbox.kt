package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.ai.LlmTool
import io.github.koyatofu.astr.core.time.toClockText
import io.github.koyatofu.astr.feature.quietmode.QuietModeFeature
import java.time.DateTimeException
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * AI に渡す道具の一覧と、AI が選んだ道具から AI リモコンのボタンへの対応（C1-5）。
 *
 * 受付票は、AI が読める言葉にして返す。「会話を終える」（T-1）はボタンではないので、進行役が扱う。
 */
@Singleton
class AiToolbox @Inject constructor(
    private val remote: AiRemote,
    private val quiet: QuietModeFeature,
    private val clock: Clock,
    private val zone: Provider<ZoneId>
) {
    val tools: List<LlmTool> = listOf(START_QUIET_MODE)

    /** 道具を使い、結果の言葉を返す。知らない道具や、値がおかしいときも、言葉で返す。 */
    suspend fun run(call: LlmEvent.ToolCall): String = try {
        when (call.name) {
            START_QUIET_MODE.name -> startQuietMode(call.input)
            else -> "その道具はない: ${call.name}"
        }
    } catch (e: BadValue) {
        "値がおかしい: ${e.message}"
    }

    private suspend fun startQuietMode(input: JsonObject): String {
        val wanted = quietEnd(input)
        val receipt = remote.startQuietMode(wanted)
        if (receipt !is Receipt.Done) return receipt.reason()
        // 前から続いている聞かないモードのほうが長いことがあるので、押した後の状態から答える
        val state = quiet.state
        val end = state.until
        val until = end?.let { "${it.toClockText(clock.now(), zone.get())} まで" } ?: "解除するまで"
        val note = when {
            state.quietEnd != null -> {
                val quietEnd = state.quietEnd.toClockText(clock.now(), zone.get())
                "今は時間割の聞かない時間の中なので、$quietEnd までは解除もできない。"
            }

            wanted != null && (end == null || end > wanted) ->
                "前からの聞かないモードのほうが長いので、早められない。" +
                    "早めたいなら、解除してから始め直す。"

            else -> ""
        }
        return "聞かないモードにした。${until}聞かない。${note}この返事は声では出ず、文字で出る"
    }

    /** 終わる時刻。両方来たら時刻を使い、どちらもなければ、解除するまで（null）。 */
    private fun quietEnd(input: JsonObject): Instant? {
        val now = clock.now()
        input.value("until")?.let { text ->
            val time = try {
                LocalTime.parse(text.contentOrNull.orEmpty().padStart(TIME_LENGTH, '0'))
            } catch (_: DateTimeException) {
                throw BadValue("until は 24 時間の「時:分」にする")
            }
            val today = now.toJavaInstant().atZone(zone.get()).with(time)
            val next = if (today.toInstant() > now.toJavaInstant()) today else today.plusDays(1)
            return next.toInstant().toKotlinInstant()
        }
        val minutes = input.value("minutes") ?: return null
        val length = minutes.intOrNull?.takeIf { it in 1..MAX_MINUTES }
            ?: throw BadValue("minutes は 1〜$MAX_MINUTES の整数にする")
        return now + length.minutes
    }

    private fun JsonObject.value(name: String): JsonPrimitive? {
        val value = this[name] ?: return null
        if (value is JsonNull) return null
        return value as? JsonPrimitive ?: throw BadValue("$name の形")
    }

    private fun Receipt<*>.reason(): String = when (this) {
        is Receipt.Done -> "できた"
        is Receipt.Rejected -> "できなかった。理由: $reason"
        is Receipt.NeedsConfirmation -> "確認が要る: $reason"
        is Receipt.Failed -> "失敗した。もう一度頼んでもらう"
    }

    private class BadValue(message: String) : Exception(message)

    private companion object {
        const val MAX_MINUTES = 24 * 60
        const val TIME_LENGTH = 5
        val START_QUIET_MODE = LlmTool(
            name = "start_quiet_mode",
            description = "聞かないモードを始める。マイクを閉じ、声も出さなくなる。" +
                "「しばらく聞かないで」「1 時間黙ってて」「7 時まで聞かないで」などと頼まれたときに使う。" +
                "minutes と until のどちらも渡さなければ、相手が解除するまで続く。" +
                "解除は AI からはできない。頼まれたら、画面か通知の「解除」を押すよう伝える。",
            inputSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("minutes") {
                        put("type", "integer")
                        put("description", "今から何分間か。1〜$MAX_MINUTES")
                    }
                    putJsonObject("until") {
                        put("type", "string")
                        put("description", "何時までか。24 時間の「時:分」。例の形は HH:mm")
                    }
                }
            }
        )
    }
}
