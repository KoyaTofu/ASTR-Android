package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.DAY
import io.github.koyatofu.astr.feature.quietmode.QuietFixture.Companion.at
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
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

    // region 記憶

    /**
     * 番号：TEST-MEM-10
     * 確かめること：記憶の道具の値がボタンに渡り、結果が言葉で返ること。
     * 成功の条件：直すと前の文が返る。忘れるのは聞いた後の発言の日時があるときだけ通る。おかしい値は断る。
     */
    @Test
    fun memories_rememberReviseForget() = runTest {
        val x = RemoteFixture()
        assertEquals(null, x.toolbox.knowledge())
        x.use("remember", """{"category": "RELATION", "text": "猫を飼っている"}""")
        val revised = x.use(
            "revise_memory",
            """{"id": 1, "category": "RELATION", "text": "犬を飼っている"}"""
        )
        assertTrue(revised, "前の文は「猫を飼っている」" in revised)
        val known = checkNotNull(x.toolbox.knowledge())
        val line = "番号 1、RELATION、2026-12-23：犬を飼っている（前の文：猫を飼っている）"
        assertTrue(known, known.endsWith(line))

        val asked = x.use("forget", """{"id": 1}""")
        assertTrue(asked, "「犬を飼っている」を忘れていいか" in asked)
        val early = x.use("confirm_forget", "{}")
        assertTrue(early, "まだ利用者の返事がない" in early)
        assertEquals("忘れるのをやめた", x.use("cancel_forget", "{}"))
        x.use("forget", """{"id": 1}""")
        x.clock.advance(3.seconds)
        val confirm = LlmEvent.ToolCall("1", "confirm_forget", JsonObject(emptyMap()))
        val cut = x.toolbox.run(confirm, Answered(x.clock.now(), heardBefore = false))
        assertTrue(cut, "まだ利用者の返事がない" in cut)
        val gone = x.toolbox.run(confirm, Answered(x.clock.now(), heardBefore = true))
        assertTrue(gone, "議事録には" in gone)
        assertTrue(x.memories.texts.isEmpty())

        val bad = listOf(
            "remember" to """{"text": "猫"}""",
            "remember" to """{"category": "CAT", "text": "猫"}""",
            "remember" to """{"category": "BASIC"}""",
            "forget" to """{"id": "猫"}"""
        )
        bad.forEach { (name, input) ->
            assertTrue(x.use(name, input).startsWith("値がおかしい"))
        }
        x.memories.failReads = true
        assertTrue("読めない" in checkNotNull(x.toolbox.knowledge()))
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
