package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.NewMessage
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.TwinProfile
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
     * 成功の条件：値がおかしいと返り、モードは通常のまま。前より早い時刻を頼まれたら、その時刻に変わる。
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
        assertTrue(text, "9:10 まで" in text)

        // 時間割の聞かない時間の中では、自動で終わるように伝えない
        x.quietParts.addQuietTime("08:00", "09:30")
        x.events.syncQuietMode()
        val inQuietTime = x.use("start_quiet_mode", """{"until": "12:00"}""")
        assertTrue(inQuietTime, "解除するまで聞かない" in inQuietTime)
        assertTrue(inQuietTime, "時間割の聞かない時間に重なる" in inQuietTime)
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

        val asked = x.use("forget", """{"memory_ids": [1]}""")
        assertTrue(asked, "まだ忘れていない" in asked && "1 件" in asked)
        val early = x.use("confirm_forget", "{}")
        assertTrue(early, "まだ利用者の返事がない" in early)
        assertEquals("忘れるのをやめた", x.use("cancel_forget", "{}"))
        x.use("forget", """{"memory_ids": [1]}""")
        x.clock.advance(3.seconds)
        val confirm = LlmEvent.ToolCall("1", "confirm_forget", JsonObject(emptyMap()))
        val cut = x.toolbox.run(confirm, Answered(x.clock.now(), heardBefore = false))
        assertTrue(cut, "まだ利用者の返事がない" in cut)
        val gone = x.toolbox.run(confirm, Answered(x.clock.now(), heardBefore = true))
        assertTrue(gone, gone.startsWith("忘れた"))
        assertTrue(x.memories.texts.isEmpty())

        val bad = listOf(
            "remember" to """{"text": "猫"}""",
            "remember" to """{"category": "CAT", "text": "猫"}""",
            "remember" to """{"category": "BASIC"}""",
            "forget" to """{"memory_ids": ["猫"]}""",
            "forget" to """{"message_ids": 1}""",
            "read_memories" to "{}",
            "find_messages" to """{"words": [" "]}""",
            "find_messages" to """{"words": ["猫"], "before": "昨日"}"""
        )
        bad.forEach { (name, input) ->
            assertTrue(x.use(name, input).startsWith("値がおかしい"))
        }
        x.memories.failReads = true
        assertTrue("読めない" in checkNotNull(x.toolbox.knowledge()))
    }

    /**
     * 番号：TEST-MEM-18
     * 確かめること：毎回送るのは種類と件数、いつも要るものだけで、ほかは AI が選んで読めること。
     * 成功の条件：いつも要るものは新しい 20 件まで中身が入る。ほかの中身は、見出しを見て番号で読むまで渡らない。
     * 読むだけの道具は、済ませた操作に数えない。
     */
    @Test
    fun memories_areReadOnDemand() = runTest {
        val x = RemoteFixture()
        x.use("remember", """{"category": "BASIC", "text": "名前は太郎", "always": true}""")
        x.use("remember", """{"category": "PREFERENCE", "title": "食べ物", "text": "辛い物が苦手"}""")
        val known = checkNotNull(x.toolbox.knowledge())
        assertTrue(known, "BASIC 1 件、PREFERENCE 1 件" in known)
        assertTrue(known, known.endsWith("番号 1、BASIC、2026-12-23：名前は太郎"))
        assertFalse(known, "辛い物" in known || "食べ物" in known)
        assertEquals(
            "番号 2、2026-12-23：食べ物",
            x.use("list_memories", """{"category": "PREFERENCE"}""")
        )
        assertTrue("ない" in x.use("list_memories", """{"category": "STYLE"}"""))
        assertEquals(
            "番号 2、PREFERENCE、2026-12-23：辛い物が苦手\n番号 9：見つからない",
            x.use("read_memories", """{"ids": [2, 9]}""")
        )
        repeat(20) {
            x.use("remember", """{"category": "BASIC", "text": "大事 $it", "always": true}""")
        }
        val many = checkNotNull(x.toolbox.knowledge())
        assertEquals(20, many.lines().count { it.startsWith("番号") })
        assertFalse(many, "名前は太郎" in many)

        repeat(201) {
            x.use("remember", """{"category": "GOAL", "title": "目標 $it", "text": "目標 $it"}""")
        }
        val first = x.use("list_memories", """{"category": "GOAL"}""")
        assertTrue(first, first.endsWith("ほかに、古いものが 1 件ある。続きは skip に 200 を渡す"))
        val rest = x.use("list_memories", """{"category": "GOAL", "skip": 200}""")
        assertEquals(1, rest.lines().size)

        val changing = x.toolbox.tools
            .filter { x.toolbox.changes(LlmEvent.ToolCall("1", it.name, JsonObject(emptyMap()))) }
            .map { it.name }
        assertFalse(
            changing.any {
                it in listOf("list_memories", "read_memories", "find_messages")
            }
        )
        assertTrue("remember" in changing && "forget" in changing)
    }

    /**
     * 番号：TEST-MEM-19
     * 確かめること：双子が議事録を言葉で探し、忘れる行を番号で選べること。
     * 成功の条件：新しい順に出て、今答えている発言は入らない。20 行を超えたら、続きの探し方が返る。
     */
    @Test
    fun messages_areFoundByWords() = runTest {
        val x = RemoteFixture()
        val session = x.conversations.currentSession(DAY).getOrThrow().id
        suspend fun say(text: String) = x.conversations.addMessage(
            NewMessage(
                session,
                x.clock.now(),
                Speaker.USER,
                InputKind.TEXT,
                text,
                MessageStatus.OK
            )
        ).getOrThrow()
        repeat(21) { say("猫 $it") }
        val asking = Answered(x.clock.now(), heardBefore = true, messageId = say("猫のこと忘れて"))
        suspend fun find(input: String) = x.toolbox.run(
            LlmEvent.ToolCall("1", "find_messages", Json.parseToJsonElement(input).jsonObject),
            asking
        )
        val found = find("""{"words": ["猫", "ねこ"]}""")
        assertTrue(found, found.startsWith("番号 21、2026-12-23、ユーザー：猫 20\n番号 20"))
        assertTrue(found, "before に 2 " in found)
        val rest = find("""{"words": ["猫"], "before": 2}""")
        assertEquals("番号 1、2026-12-23、ユーザー：猫 0", rest)
        assertTrue("ない" in find("""{"words": ["犬"]}"""))
        x.conversations.failWrites = true
        assertTrue("読めない" in find("""{"words": ["猫"]}"""))
    }

    // endregion

    // region 話し方

    /**
     * 番号：TEST-TWIN-07
     * 確かめること：話し方の道具の値がボタンに渡り、名前と性格を変える道具がないこと。
     * 成功の条件：渡した項目だけが変わる。決まった値でない口調は通らない。STYLE の記憶は見られるが、足せない。
     */
    @Test
    fun changeSpeech_changesOnlySpeech() = runTest {
        val x = RemoteFixture()
        val input = """{"politeness": "CASUAL", "dialect": "関西弁", "call_me": null}"""
        val changed = x.use("change_speech", input)
        assertTrue(changed, "この返事から" in changed && "これからは" in changed)
        assertEquals(
            TwinProfile(politeness = Politeness.CASUAL, dialect = "関西弁"),
            x.settings.settings.value.twin
        )
        x.use("change_speech", """{"call_me": "あなた", "reply_note": "短く", "dialect": ""}""")
        assertEquals(
            TwinProfile(politeness = Politeness.CASUAL, callMe = "あなた", replyNote = "短く"),
            x.settings.settings.value.twin
        )
        listOf("""{"politeness": "casual"}""", """{"dialect": ["関西弁"]}""").forEach {
            assertTrue(x.use("change_speech", it).startsWith("値がおかしい"))
        }
        assertTrue("変えるものがない" in x.use("change_speech", "{}"))

        val style = """{"category": "STYLE", "text": "短い返事が好き"}"""
        assertTrue(x.use("remember", style).startsWith("値がおかしい"))
        assertTrue(x.memories.texts.isEmpty())
        val names = x.toolbox.tools.map { it.name }
        assertFalse(names.toString(), names.any { "personality" in it || "twin" in it })
        val withStyle = x.toolbox.tools.filter { "\"STYLE\"" in it.inputSchema.toString() }
        assertEquals(listOf("list_memories"), withStyle.map { it.name })
        val speech = x.toolbox.tools.single { it.name == "change_speech" }
        assertEquals(
            setOf("politeness", "dialect", "call_me", "reply_note"),
            speech.inputSchema.getValue("properties").jsonObject.keys
        )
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
        assertTrue(text, "9:03:00" in text && "「3分のタイマーをかけたよ」" in text)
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
