package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiToolboxTest {
    private suspend fun RemoteFixture.use(name: String, input: String): String =
        toolbox.run(LlmEvent.ToolCall("1", name, Json.parseToJsonElement(input).jsonObject))

    // region 聞かないモード

    /**
     * 番号：TEST-QUIET-05
     * 確かめること：分と「何時まで」が正しい時刻になり、結果が言葉で返ること。
     * 成功の条件：過ぎた時刻は次の日になり、どちらもなければ解除するまでになる。
     */
    @Test
    fun startQuietMode_convertsTimes() = runTest {
        suspend fun endOf(input: String): Pair<Instant?, String> {
            val x = RemoteFixture()
            x.events.syncQuietMode()
            val text = x.use("start_quiet_mode", input)
            assertEquals(AstrMode.QUIET, x.quiet.state.mode)
            return x.quiet.state.until to text
        }
        val (hour, hourText) = endOf("""{"minutes": 60}""")
        assertEquals(at("10:00"), hour)
        assertTrue(hourText, "10:00 まで" in hourText && "文字で出る" in hourText)
        assertEquals(at("12:30"), endOf("""{"until": "12:30", "minutes": 5}""").first)
        assertEquals(at("07:00", DAY.plusDays(1)), endOf("""{"until": "7:00"}""").first)
        val (open, openText) = endOf("""{"minutes": null}""")
        assertEquals(null, open)
        assertTrue(openText, "解除するまで" in openText)
    }

    /**
     * 番号：TEST-QUIET-05
     * 確かめること：おかしな値では始めず、解除の道具がないこと。
     * 成功の条件：値がおかしいと返り、モードは通常のまま。前より早い時刻を頼まれたら、早められないと返る。
     */
    @Test
    fun startQuietMode_badValuesAndNoRelease() = runTest {
        val x = RemoteFixture()
        x.events.syncQuietMode()
        val bad = listOf(
            """{"minutes": 0}""",
            """{"minutes": 1441}""",
            """{"minutes": "たくさん"}""",
            """{"until": "25:00"}""",
            """{"until": ["7:00"]}"""
        )
        bad.forEach { input ->
            val text = x.use("start_quiet_mode", input)
            assertTrue(text, text.startsWith("値がおかしい"))
        }
        assertEquals(AstrMode.NORMAL, x.quiet.state.mode)

        x.use("start_quiet_mode", """{"minutes": 60}""")
        val text = x.use("start_quiet_mode", """{"minutes": 10}""")
        assertTrue(text, "早められない" in text && "10:00 まで" in text)

        // 時間割の聞かない時間の中では、自動で終わるように伝えない
        x.quietParts.addQuietTime("08:00", "09:30")
        x.events.syncQuietMode()
        val inQuietTime = x.use("start_quiet_mode", """{"until": "12:00"}""")
        assertTrue(inQuietTime, "解除するまで聞かない" in inQuietTime)
        assertTrue(inQuietTime, "9:30 までは解除もできない" in inQuietTime)
        assertFalse(x.toolbox.tools.any { "release" in it.name })
        assertTrue("その道具はない" in x.use("release_quiet_mode", "{}"))
        assertEquals(AstrMode.QUIET, x.quiet.state.mode)
    }

    // endregion

    // region タイマー

    /**
     * 番号：TEST-TIMER-08
     * 確かめること：AI の道具の値が正しくボタンに渡り、結果が言葉で返ること。
     * 成功の条件：かけると鳴る時刻が返り、動いているタイマーが今の様子に出る。番号なしは鳴っているものだけを止める。
     */
    @Test
    fun timers_startStopAndSituation() = runTest {
        val x = RemoteFixture()
        assertEquals(null, x.toolbox.situation())
        val text = x.use("start_timer", """{"seconds": 180, "label": "パスタ"}""")
        assertTrue(text, "9:03:00" in text)
        assertEquals(
            "動いているタイマー：\n番号 1、パスタ、12/23 9:03:00 に鳴る",
            x.toolbox.situation()
        )
        val nothing = x.use("stop_timer", "{}")
        assertTrue(nothing, "鳴っているタイマーがない" in nothing)
        assertEquals("止めた", x.use("stop_timer", """{"id": 1}"""))
        assertEquals(null, x.toolbox.situation())

        val bad = listOf("start_timer" to "{}", "stop_timer" to """{"id": "パスタ"}""")
        bad.forEach { (name, input) ->
            assertTrue(x.use(name, input).startsWith("値がおかしい"))
        }
        assertTrue("長さがおかしい" in x.use("start_timer", """{"seconds": 0}"""))
    }

    // endregion
}
