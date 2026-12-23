package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.ai.LlmTool
import io.github.koyatofu.astr.core.time.nextAfter
import io.github.koyatofu.astr.core.time.toClockText
import io.github.koyatofu.astr.feature.alarm.AlarmFeature
import io.github.koyatofu.astr.feature.quietmode.QuietModeFeature
import java.time.DateTimeException
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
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
    private val alarms: AlarmFeature,
    private val memory: MemoryTools,
    private val speech: SpeechTool,
    private val clock: Clock,
    private val zone: Provider<ZoneId>
) {
    val tools: List<LlmTool> =
        listOf(START_QUIET_MODE, START_TIMER, STOP_TIMER, speech.tool) + memory.tools

    /**
     * 道具を使い、結果の言葉を返す。知らない道具や、値がおかしいときも、言葉で返す。
     *
     * [answered] は、双子が今答えている利用者の発言。分からなければ null。
     */
    suspend fun run(call: LlmEvent.ToolCall, answered: Answered? = null): String = try {
        when (call.name) {
            START_QUIET_MODE.name -> startQuietMode(call.input)
            START_TIMER.name -> startTimer(call.input)
            STOP_TIMER.name -> stopTimer(call.input)
            speech.tool.name -> speech.run(call.input)
            else -> memory.run(call, answered) ?: "その道具はない: ${call.name}"
        }
    } catch (e: BadValue) {
        "値がおかしい: ${e.message}"
    }

    private suspend fun startQuietMode(input: JsonObject): String {
        val wanted = quietEnd(input)
        val receipt = remote.startQuietMode(wanted)
        if (receipt !is Receipt.Done) return receipt.reason()
        // 時間割の聞かない時間の中では、頼まれた時刻に終わらないので、押した後の状態から答える
        val end = quiet.state.until
        val until = end?.let { "${it.toClockText(clock.now(), zone.get())} まで" } ?: "解除するまで"
        val note = if (wanted != null && end == null) {
            "時間割の聞かない時間に重なるので、頼まれた時刻では終わらない。"
        } else {
            ""
        }
        return "聞かないモードにした。${until}聞かない。${note}この返事は声では出ず、文字で出る"
    }

    private suspend fun startTimer(input: JsonObject): String {
        val seconds = input.value("seconds")?.intOrNull
            ?: throw BadValue("seconds は整数にする")
        val receipt = remote.startTimer(seconds.seconds, input.value("label")?.contentOrNull)
        if (receipt !is Receipt.Done) return receipt.reason()
        val started = alarms.state.timers.maxByOrNull { it.id }
        val length = seconds.seconds.toLengthText()
        return "${length}のタイマーをかけた。鳴る時刻は ${started?.dueAt?.toClock()}。" +
            "聞き間違いに気づけるように、「${length}のタイマーをかけたよ」のように、長さを必ず言う"
    }

    private suspend fun stopTimer(input: JsonObject): String {
        val id = input.value("id")?.let {
            it.longOrNull ?: throw BadValue("id は、動いているタイマーの番号にする")
        }
        val receipt = remote.stopTimer(id)
        return if (receipt is Receipt.Done) "止めた" else receipt.reason()
    }

    /** 使うと、何かが変わる道具か。読むだけの道具は、同じことを二度しても困らない。 */
    fun changes(call: LlmEvent.ToolCall): Boolean = call.name !in memory.readingTools

    /** AI に毎回伝える、覚えていることの種類と、いつも要るもの。何もなければ null。 */
    suspend fun knowledge(): String? = memory.knowledge()

    /** AI に毎回伝える、今の様子。何もなければ null。残り時間ではなく時刻で書き、毎回変わらないようにする。 */
    fun situation(): String? {
        val timers = alarms.state.timers.ifEmpty { return null }
        return timers.joinToString("\n", prefix = "動いているタイマー：\n") {
            val how = if (it.ringing) "鳴っている" else "${it.dueAt.toClock()} に鳴る"
            "番号 ${it.id}、${it.label ?: "名前なし"}、$how"
        }
    }

    private fun Duration.toLengthText(): String = toComponents { hours, minutes, seconds, _ ->
        listOf(hours to "時間", minutes.toLong() to "分", seconds.toLong() to "秒")
            .filter { (number, _) -> number > 0 }
            .joinToString("") { (number, unit) -> "$number$unit" }
    }

    private fun Instant.toClock(): String =
        TIME_WITH_SECONDS.format(toJavaInstant().atZone(zone.get()))

    /** 終わる時刻。両方来たら時刻を使い、どちらもなければ、解除するまで（null）。 */
    private fun quietEnd(input: JsonObject): Instant? {
        val now = clock.now()
        input.value("until")?.let { text ->
            val time = try {
                LocalTime.parse(text.contentOrNull.orEmpty().padStart(TIME_LENGTH, '0'))
            } catch (_: DateTimeException) {
                throw BadValue("until は 24 時間の「時:分」にする")
            }
            return time.nextAfter(now, zone.get())
        }
        val minutes = input.value("minutes") ?: return null
        val length = minutes.intOrNull?.takeIf { it in 1..MAX_MINUTES }
            ?: throw BadValue("minutes は 1〜$MAX_MINUTES の整数にする")
        return now + length.minutes
    }

    private companion object {
        const val MAX_MINUTES = 24 * 60
        const val TIME_LENGTH = 5
        val TIME_WITH_SECONDS: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d H:mm:ss")
        val START_QUIET_MODE = LlmTool(
            name = "start_quiet_mode",
            description = "聞かないモードを始める。マイクを閉じ、声も出さなくなる。" +
                "「しばらく聞かないで」「1 時間黙ってて」「7 時まで聞かないで」などと頼まれたときに使う。" +
                "minutes と until のどちらも渡さなければ、相手が解除するまで続く。" +
                "もう聞かないモード中でも、後から言われた長さや時刻で上書きする。" +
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
        val START_TIMER = LlmTool(
            name = "start_timer",
            description = "タイマーをかける。「3 分計って」「10 分たったら教えて」などと頼まれたときに使う。" +
                "時間が来ると、機械音で知らせる。何時に鳴らすかを決めるアラームではない。",
            inputSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("seconds") {
                        put("type", "integer")
                        put("description", "長さ（秒）。1 以上")
                    }
                    putJsonObject("label") {
                        put("type", "string")
                        put("description", "何のタイマーか。20 字まで。言われなければ渡さない")
                    }
                }
                putJsonArray("required") { add("seconds") }
            }
        )
        val STOP_TIMER = LlmTool(
            name = "stop_timer",
            description = "タイマーを止めるか、やめる。id を渡さなければ、鳴っているものだけを全部止める。" +
                "まだ鳴っていないものをやめるときは、id を渡す。どれか分からなければ、先に聞く。",
            inputSchema = buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("id") {
                        put("type", "integer")
                        put("description", "動いているタイマーの番号")
                    }
                }
            }
        )
    }
}
