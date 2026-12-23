package io.github.koyatofu.astr.agent

import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.ai.FallbackLines
import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.core.ai.PromptBuilder
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.NewMessage
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.memory.MemoryCategory
import io.github.koyatofu.astr.data.memory.NewMemory
import io.github.koyatofu.astr.data.usage.FakeUsageRepository
import io.github.koyatofu.astr.data.usage.TokenCounts
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.frontdesk.DeskFixture
import io.github.koyatofu.astr.remote.RemoteFixture
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TwinAgentTest {
    private class Fixture(scope: CoroutineScope) {
        val f = DeskFixture(scope)
        val llm = FakeLlmClient()
        val usage = FakeUsageRepository()
        val remotes = RemoteFixture(f.clock, f.settings, llm, f.mode, f.conversations)
        val agent = TwinAgent(
            f.desk,
            llm,
            PromptBuilder { f.zone },
            f.conversations,
            f.settings,
            UsageMeter(usage, f.settings, f.clock) { f.zone },
            remotes.toolbox,
            remotes.ai,
            scope
        )
    }

    private fun agentTest(body: suspend TestScope.(Fixture) -> Unit) = runTest {
        val fixture = Fixture(backgroundScope)
        fixture.f.saveKey()
        fixture.agent.start()
        runCurrent()
        body(fixture)
    }

    private val tokens = TokenCounts(input = 10, output = 5, cacheWrite = 0, cacheRead = 0)
    private val done = LlmEvent.Completed("end_turn", tokens)

    private fun says(vararg parts: String): Flow<LlmEvent> =
        flowOf(*parts.map { LlmEvent.TextDelta(it) }.toTypedArray(), done)

    private fun tool(name: String, sleep: Boolean = false) =
        LlmEvent.ToolCall("call-$name", name, buildJsonObject { put("sleep", sleep) })

    // region 記憶

    /**
     * 番号：TEST-MEM-11
     * 確かめること：覚えていることが AI への頼みに入り、読めなくても会話が続くこと。
     * 成功の条件：指示の次に覚えていることがあり、キャッシュの印は全部で 4 つまで。読めないときも返事が残る。
     */
    @Test
    fun memories_areSent_andFailureDoesNotStopReply() = agentTest { x ->
        x.remotes.memories.add(
            NewMemory(MemoryCategory.BASIC, "猫を飼っている", alwaysSent = true),
            x.f.clock.now()
        )
        x.llm.replies += says("猫は元気？")
        x.f.desk.send("おはよう")
        runCurrent()
        val request = x.llm.requests.single()
        assertTrue(request.system[1].text, "猫を飼っている" in request.system[1].text)
        assertTrue(request.system[1].cached)
        assertTrue(request.system.count { it.cached } + request.messages.count { it.cached } <= 4)

        x.remotes.memories.readDelay = 1.minutes
        x.llm.replies += says("そうだね。")
        x.f.desk.send("遅い")
        advanceTimeBy(3.seconds)
        assertEquals("そうだね。", x.f.rows.last().text)
        x.remotes.memories.readDelay = 0.seconds

        x.remotes.memories.failReads = true
        x.llm.replies += says("うん。")
        x.f.desk.send("二")
        runCurrent()
        assertTrue("読めない" in x.llm.requests.last().system[1].text)
        assertEquals("うん。", x.f.rows.last().text)
    }

    /**
     * 番号：TEST-MEM-10
     * 確かめること：忘れる決定に、双子が今答えている発言の日時が付くこと。
     * 成功の条件：同じ返事の中や、聞く前の発言への返事では消えない。後から新しい発言が来ても了承とみなさない。
     */
    @Test
    fun confirmForget_usesTheAnsweredUtterance() = agentTest { x ->
        x.remotes.memories.add(MemoryCategory.BASIC, "猫", x.f.clock.now())
        val forget = LlmEvent.ToolCall(
            "1",
            "forget",
            buildJsonObject {
                putJsonArray("memory_ids") { add(1) }
            }
        )
        val confirm = LlmEvent.ToolCall("2", "confirm_forget", buildJsonObject {})
        // 聞いたのと同じ返事の中で、自分で決めようとする
        x.llm.replies += flowOf(forget, done)
        x.llm.replies += flowOf(confirm, done)
        x.llm.replies += says("忘れていい？")
        x.f.desk.send("猫のこと忘れて")
        runCurrent()
        assertEquals(listOf("猫"), x.remotes.memories.texts)

        // 忘れていいかを聞く返事が届く前に、次の発言が来る
        x.llm.replies += flow {
            emit(forget)
            emit(done)
        }
        x.llm.replies += flow { awaitCancellation() }
        x.f.desk.send("やっぱり猫のこと忘れて")
        runCurrent()
        x.f.clock.advance(1.seconds)
        x.llm.replies += flowOf(confirm, done)
        x.llm.replies += says("忘れていい？")
        x.f.desk.send("ところで明日は晴れる？")
        runCurrent()
        assertEquals(listOf("猫"), x.remotes.memories.texts)

        x.f.clock.advance(5.seconds)
        x.llm.replies += flowOf(confirm, done)
        x.llm.replies += says("忘れたよ。")
        x.f.desk.send("いいよ")
        runCurrent()
        assertTrue(x.remotes.memories.texts.isEmpty())
    }

    // endregion

    // region 返事

    /**
     * 番号：TEST-CONV-56
     * 確かめること：返事が 1 文ずつ窓口係に渡り、つなげると元の文字と同じになること。
     * 成功の条件：声の会話中は文ごとに読み上げられ、議事録に全文が残り、使用量が 1 回分記録される。
     */
    @Test
    fun reply_isHandedOverSentenceBySentence() = agentTest { x ->
        x.llm.replies += says("おは", "よう。元気", "？ 私は元気")
        x.f.desk.startVoice()
        x.f.desk.send("おはよう")
        runCurrent()
        advanceTimeBy(5_000)

        assertEquals(listOf("おはよう。", "元気？", "私は元気"), x.f.mouth.spoken)
        assertEquals("おはよう。元気？ 私は元気", x.f.rows.last().text)
        assertEquals(MessageStatus.OK, x.f.rows.last().status)
        assertEquals(UsagePurpose.CONVERSATION, x.usage.records.single().purpose)
        assertEquals("今は声の会話中です。", x.llm.requests.single().system.last().text)
    }

    /**
     * 番号：TEST-CONV-56
     * 確かめること：AI の失敗の原因が窓口係に渡り、返事が閉じること。
     * 成功の条件：何も届かなければ予備の文、途中まで届いていれば印つきで残る。
     */
    @Test
    fun failure_isPassedToDesk() = agentTest { x ->
        val failed = LlmEvent.Failed(LlmFailure(FailureCause.UNAVAILABLE, "529"))
        repeat(2) { x.llm.replies += flowOf(failed) }
        x.f.desk.send("一")
        advanceTimeBy(1.seconds)
        assertEquals(FailureCause.UNAVAILABLE, x.f.rows.last().failure)

        x.llm.replies += flowOf(LlmEvent.TextDelta("それは"), failed)
        x.f.desk.send("二")
        runCurrent()
        assertEquals("それは" + FallbackLines.CUT_MARK, x.f.rows.last().text)
    }

    /**
     * 番号：TEST-CONV-74
     * 確かめること：何も届かずに失敗したら、一度だけ自動でやり直すこと。
     * 成功の条件：2 回目で届けば、ふつうの返事になる。空の返事もやり直す。残高がないときは、やり直さない。
     */
    @Test
    fun emptyFailure_isRetriedOnce() = agentTest { x ->
        val busy = LlmEvent.Failed(LlmFailure(FailureCause.UNAVAILABLE, "529"))
        listOf(flowOf(busy), flowOf<LlmEvent>(done)).forEach { first ->
            x.llm.requests.clear()
            x.llm.replies += first
            x.llm.replies += says("おはよう。")
            x.f.desk.send("おはよう")
            advanceTimeBy(1.seconds)
            assertEquals(2, x.llm.requests.size)
            assertEquals("おはよう。", x.f.rows.last().text)
            assertEquals(MessageStatus.OK, x.f.rows.last().status)
        }

        x.llm.requests.clear()
        x.llm.replies += flowOf(LlmEvent.Failed(LlmFailure(FailureCause.NO_CREDIT, "400")))
        x.f.desk.send("ねえ")
        advanceTimeBy(1.seconds)
        assertEquals(1, x.llm.requests.size)
        assertEquals(FailureCause.NO_CREDIT, x.f.rows.last().failure)
    }

    /**
     * 番号：TEST-CONV-58
     * 確かめること：返事待ちが消えたら、AI への呼び出しが止まること。
     * 成功の条件：締め切りで返事が閉じると、続いていた呼び出しがキャンセルされる。
     */
    @Test
    fun closedReply_cancelsAiCall() = agentTest { x ->
        var stopped: Throwable? = null
        x.llm.replies += flow<LlmEvent> { awaitCancellation() }.onCompletion { stopped = it }
        x.f.desk.send("聞いて")
        runCurrent()
        assertNull(stopped)

        advanceTimeBy(10_100)
        runCurrent()
        assertTrue(stopped is CancellationException)
        assertEquals(FailureCause.DEADLINE, x.f.rows.last().failure)
    }

    /**
     * 番号：TEST-CONV-67
     * 確かめること：使用量の記録が遅くても、返事を待たせないこと。
     * 成功の条件：記録に 1 分かかっても、最後の文まですぐ届いて返事が終わる。
     */
    @Test
    fun slowUsageRecord_doesNotDelayReply() = agentTest { x ->
        x.usage.writeDelay = 1.minutes
        x.llm.replies += says("すぐ届くよ。")
        x.f.desk.send("聞いて")
        runCurrent()

        assertEquals("すぐ届くよ。", x.f.rows.last().text)
        assertEquals(MessageStatus.OK, x.f.rows.last().status)
    }

    // endregion

    // region 道具

    /**
     * 番号：TEST-CONV-08
     * 確かめること：T-1 で声の会話が終わり、あいさつの後に AI へ聞き直さないこと。
     * 成功の条件：あいさつを読み終えると声の会話が終わり、寝る意思が残り、AI に聞いたのは 1 回だけ。
     */
    @Test
    fun endConversationTool_afterGreeting_asksOnce() = agentTest { x ->
        x.llm.replies += flowOf(
            LlmEvent.TextDelta("おやすみ。"),
            tool("end_conversation", sleep = true),
            done
        )
        x.f.desk.startVoice()
        x.f.desk.send("おやすみ")
        runCurrent()
        advanceTimeBy(1_100)
        runCurrent()

        assertEquals(false, x.f.state.inVoice)
        assertEquals(true, x.f.state.sleepIntent)
        assertEquals(1, x.llm.requests.size)
        assertEquals("おやすみ。", x.f.rows.last().text)
    }

    /**
     * 番号：TEST-CONV-57
     * 確かめること：道具の結果を AI に返して続きを聞くこと。
     * 成功の条件：2 回目に送る中身の最後に、道具の呼び出しと、同じ番号の結果が並ぶ。
     */
    @Test
    fun toolResult_isReturnedToAi() = agentTest { x ->
        x.llm.replies += flowOf(tool("end_conversation"), done)
        x.llm.replies += says("またね。")
        x.f.desk.send("じゃあね")
        runCurrent()

        val (call, result) = x.llm.requests[1].messages.takeLast(2)
        assertEquals("call-end_conversation", call.toolCalls.single().id)
        assertEquals("call-end_conversation", result.toolResults.single().callId)
        assertEquals("またね。", x.f.rows.last().text)
        assertEquals(2, x.usage.records.size)
    }

    /**
     * 番号：TEST-CONV-57
     * 確かめること：道具の呼び出しが続いても、5 回で打ち切り、黙って終わらないこと。
     * 成功の条件：AI に聞くのが 5 回で止まり、いっぱいいっぱいだと謝る文が残る。
     */
    @Test
    fun endlessTools_stopAfterFiveRounds() = agentTest { x ->
        repeat(10) { x.llm.replies += flowOf(tool("unknown"), done) }
        x.f.desk.send("ずっと")
        runCurrent()

        assertEquals(5, x.llm.requests.size)
        assertEquals(FallbackLines.OVERLOADED, x.f.rows.last().text)
        assertEquals(MessageStatus.OK, x.f.rows.last().status)
    }

    /**
     * 番号：TEST-CONV-57
     * 確かめること：自動のやり直しも 5 回に数え、打ち切る前に済ませた操作を次の返事に引き継ぐこと。
     * 成功の条件：失敗を挟んでも AI に聞くのは 5 回まで。やり直しは 1 回だけ。次の頼みに、済ませた操作が入る。
     */
    @Test
    fun retriesCountAsRounds_andToolsSurviveCut() = agentTest { x ->
        val timer = LlmEvent.ToolCall("1", "start_timer", buildJsonObject { put("seconds", 60) })
        val busy = LlmEvent.Failed(LlmFailure(FailureCause.UNAVAILABLE, "529"))
        x.llm.replies += flowOf(busy)
        x.llm.replies += flowOf(timer, done)
        repeat(8) { x.llm.replies += flowOf(tool("unknown"), done) }
        x.f.desk.send("1 分計って、いろいろして")
        advanceTimeBy(1.seconds)
        assertEquals(5, x.llm.requests.size)
        assertEquals(FallbackLines.OVERLOADED, x.f.rows.last().text)

        x.llm.replies.clear()
        x.llm.requests.clear()
        x.llm.replies += flowOf(busy)
        x.llm.replies += flowOf(tool("unknown"), done)
        x.llm.replies += flowOf(busy)
        x.f.desk.send("続けて")
        advanceTimeBy(2.seconds)
        assertTrue("start_timer" in x.llm.requests.first().system.last().text)
        assertEquals(3, x.llm.requests.size)
        assertEquals(FailureCause.UNAVAILABLE, x.f.rows.last().failure)
    }

    /**
     * 番号：TEST-CONV-75
     * 確かめること：考えている途中に次の発言が来ても、済ませた操作を二度しないように AI に伝えること。
     * 成功の条件：前の操作が終わってから次の頼みを送り、操作の結果と前の発言が入る。答え終えた次の頼みには入らない。
     */
    @Test
    fun supersededReply_handsOverFinishedTools() = agentTest { x ->
        val timer = LlmEvent.ToolCall("1", "start_timer", buildJsonObject { put("seconds", 60) })
        x.remotes.timerParts.saved.addDelay = 1.seconds
        x.llm.replies += flowOf(timer, done)
        x.f.desk.send("1 分計って")
        runCurrent()
        x.llm.replies += says("前の話の答えは、かけたよ。今は 9 時。")
        x.f.desk.send("今何時？")
        runCurrent()
        assertEquals(1, x.llm.requests.size)
        advanceTimeBy(2.seconds)

        val next = x.llm.requests.last().system.last().text
        assertTrue(next, "start_timer" in next && "1分のタイマーをかけた" in next)
        assertTrue(next, "1 分計って" in next && "前の話の答えは" in next)
        assertEquals(1, x.remotes.alarms.state.timers.size)

        x.llm.replies += says("うん。")
        x.f.desk.send("ありがとう")
        runCurrent()
        val later = x.llm.requests.last().system.last().text
        assertTrue(later, "start_timer" !in later && "まだ答えていない" !in later)
    }

    // endregion

    // region 要約

    private suspend fun Fixture.fill(turns: Int) {
        val session = f.conversations.currentSession(LocalDate.of(2027, 1, 15)).getOrThrow().id
        repeat(turns) {
            for (speaker in Speaker.entries) {
                f.conversations.addMessage(
                    NewMessage(
                        session,
                        f.clock.now(),
                        speaker,
                        InputKind.TEXT,
                        "$speaker$it",
                        MessageStatus.OK
                    )
                )
            }
        }
    }

    /**
     * 番号：TEST-CONV-18
     * 確かめること：そのままの往復が 30 になると、古い 10 往復が要約に回ること。
     * 成功の条件：30 往復目の後に要約が保存され、要約した範囲が 10 往復目の返事の行になる。
     */
    @Test
    fun thirtyTurns_foldsOldestTen() = agentTest { x ->
        x.fill(29)
        x.llm.replies += says("うん。")
        x.llm.replies += says("前半の要約")
        x.f.desk.send("三十回目")
        runCurrent()

        val session = x.f.conversations.sessions.value.single()
        assertEquals("前半の要約", session.summary)
        assertEquals(20L, session.summarizedMessageId)
        assertEquals(UsagePurpose.SUMMARY, x.usage.records.last().purpose)
    }

    /**
     * 番号：TEST-CONV-19
     * 確かめること：要約に失敗しても往復は減らず、次の往復で作り直すこと。
     * 成功の条件：失敗の後は要約がないままで、次の往復の後に保存される。
     */
    @Test
    fun foldFailure_isRetriedNextTurn() = agentTest { x ->
        x.fill(29)
        x.llm.replies += says("うん。")
        x.llm.replies += flowOf(LlmEvent.Failed(LlmFailure(FailureCause.UNAVAILABLE, "529")))
        x.f.desk.send("三十回目")
        runCurrent()
        assertNull(x.f.conversations.sessions.value.single().summary)

        x.llm.replies += says("はい。")
        x.llm.replies += says("要約")
        x.f.desk.send("三十一回目")
        runCurrent()
        assertEquals("要約", x.f.conversations.sessions.value.single().summary)
    }

    // endregion

    // region 今の様子

    /**
     * 番号：TEST-TIMER-08
     * 確かめること：動いているタイマーが、毎回 AI に伝わること。
     * 成功の条件：タイマーをかけた後の頼みに、番号と名前が入る。かける道具も渡している。
     */
    @Test
    fun runningTimers_areSentToAi() = agentTest { x ->
        x.remotes.alarms.startTimer(
            Call(Caller.Ai, "test", null, x.f.clock.now(), null),
            3.minutes,
            "パスタ"
        )
        x.llm.replies += says("あと 3 分。")
        x.f.desk.send("あと何分？")
        runCurrent()
        val request = x.llm.requests.single()
        assertTrue("番号 1、パスタ" in request.system.last().text)
        assertTrue(request.tools.any { it.name == "start_timer" })
    }

    // endregion
}
