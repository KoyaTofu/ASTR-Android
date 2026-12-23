package io.github.koyatofu.astr.agent

import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.core.ai.LlmMessage
import io.github.koyatofu.astr.core.ai.PromptBuilder
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.NewMessage
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.SetupProgress
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.data.usage.FakeUsageRepository
import io.github.koyatofu.astr.data.usage.TokenCounts
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.frontdesk.Activity
import io.github.koyatofu.astr.frontdesk.DeskFixture
import io.github.koyatofu.astr.frontdesk.Notice
import io.github.koyatofu.astr.remote.RemoteFixture
import java.time.LocalDate
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 最初のあいさつ、双子の設定を送ること、性格の土台を作ること。 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirstDayTest {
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
        val introducedAt get() = f.settings.settings.value.setup.introducedAt
        val personality get() = f.settings.settings.value.twin.personality

        suspend fun setTwin(twin: TwinProfile) {
            f.settings.update { it.copy(twin = twin) }.getOrThrow()
        }
    }

    /** はじめての設定を終えて、まだ会話の画面を開いていないところから始める。 */
    private fun firstDay(body: suspend TestScope.(Fixture) -> Unit) = runTest {
        val x = Fixture(backgroundScope)
        x.f.saveKey()
        x.f.settings.update { it.copy(setup = SetupProgress(x.f.clock.now(), x.f.clock.now())) }
        x.agent.start()
        runCurrent()
        body(x)
    }

    private val done = LlmEvent.Completed("end_turn", TokenCounts(10, 5, 0, 0))
    private val broken = LlmEvent.Failed(LlmFailure(FailureCause.UNAVAILABLE, "テスト"))
    private val answers = PersonalityAnswers(worry = 0, tempo = 2)

    private fun says(vararg parts: String): Flow<LlmEvent> =
        flowOf(*parts.map { LlmEvent.TextDelta(it) }.toTypedArray(), done)

    // region 最初のあいさつ

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：会話を開くと双子から声で話し始め、最後まで届いたら 1 回だけになること。
     * 成功の条件：発言がないまま返事が残り、読み終えたら聞き始める。待つ間と後で開き直しても増えない。
     */
    @Test
    fun open_greetsOnceByVoice() = firstDay { x ->
        x.llm.replies += flow {
            delay(1.seconds)
            emit(LlmEvent.TextDelta("はじめまして。"))
            emit(done)
        }
        x.f.desk.open()
        runCurrent()
        assertTrue(x.f.state.inVoice)
        assertEquals(Activity.THINKING, x.f.state.activity)
        x.f.desk.open()
        advanceTimeBy(3.seconds)

        assertEquals(listOf("はじめまして。"), x.f.rows.map { it.text })
        assertEquals(listOf("はじめまして。"), x.f.mouth.spoken)
        assertEquals(Activity.LISTENING, x.f.state.activity)
        assertNotNull(x.introducedAt)
        x.f.desk.endVoice()
        x.f.desk.open()
        runCurrent()
        assertEquals(1, x.f.rows.size)
        assertEquals(1, x.remotes.pressed("profile.finish_introduction"))
    }

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：マイクを使えなければ、文字だけであいさつすること。
     * 成功の条件：声の会話にならず、読み上げもなく、返事だけが残る。
     */
    @Test
    fun open_withoutMicrophone_greetsInText() = firstDay { x ->
        x.f.micGranted = false
        x.llm.replies += says("はじめまして。")
        x.f.desk.open()
        runCurrent()
        assertFalse(x.f.state.inVoice)
        assertNull(x.f.state.notice)
        assertEquals("はじめまして。", x.f.rows.single().text)
        assertTrue(x.f.mouth.spoken.isEmpty())
        assertNotNull(x.introducedAt)
    }

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：あいさつの失敗を、ふだんの会話と同じに扱うこと。
     * 成功の条件：自動で 1 回やり直し、だめなら「もう一回やって」と残る。開き直しても頼まず、「もう一度送る」で聞き直せる。
     */
    @Test
    fun greeting_failed_isTreatedAsOrdinaryReply() = firstDay { x ->
        x.f.micGranted = false
        repeat(2) { x.llm.replies += flowOf(broken) }
        x.f.desk.open()
        advanceTimeBy(1.seconds)
        assertEquals(2, x.llm.requests.size)
        assertEquals(MessageStatus.FAILED, x.f.rows.single().status)
        assertEquals("ごめん、失敗した。もう一回やって", x.f.rows.single().text)
        x.f.desk.open()
        runCurrent()
        assertEquals(1, x.f.rows.size)

        x.llm.replies += says("はじめまして。")
        x.f.desk.retryLast()
        runCurrent()
        assertEquals("はじめまして。", x.f.rows.last().text)
        assertTrue("はじめての会話" in x.llm.requests.last().system.last().text)
    }

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：議事録を読み書きできなければ、案内を出して、あいさつしないこと。
     * 成功の条件：保存できないの案内が出て、声の会話にならず、AI に頼まない。直れば次に開いたときにあいさつする。
     */
    @Test
    fun open_storageFails_showsNotice() = firstDay { x ->
        x.f.conversations.failWrites = true
        x.f.desk.open()
        runCurrent()
        assertEquals(Notice.STORAGE_FAILED, x.f.state.notice)
        assertFalse(x.f.state.inVoice)
        assertTrue(x.llm.requests.isEmpty())

        x.f.conversations.failWrites = false
        x.llm.replies += says("はじめまして。")
        x.f.desk.open()
        runCurrent()
        assertEquals(1, x.f.rows.size)
    }

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：API キーがなければ頼まず、入れた後に開くとあいさつすること。ネットがなければ、ふだんと同じ予備の文になること。
     * 成功の条件：API キーがなければ案内が出て、行が増えない。ネットがなければ、つながっていないという文が残る。
     */
    @Test
    fun open_withoutKeyOrNetwork() = firstDay { x ->
        x.f.settings.clearApiKey()
        x.f.desk.open()
        runCurrent()
        assertEquals(Notice.NO_API_KEY, x.f.state.notice)
        assertTrue(x.f.rows.isEmpty())

        x.f.saveKey()
        x.f.network.isOnline.value = false
        x.f.desk.open()
        runCurrent()
        assertEquals(FailureCause.NO_NETWORK, x.f.rows.single().failure)
        assertTrue(x.llm.requests.isEmpty())
    }

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：途中で話すとその話が優先され、途中まで届いた次の日にはあいさつしないこと。
     * 成功の条件：話した後の頼みにはあいさつの指示がない。次の日に開いても行が増えない。
     */
    @Test
    fun greeting_interruptedByUtterance_isNotRepeated() = firstDay { x ->
        x.f.micGranted = false
        x.llm.replies += flow {
            emit(LlmEvent.TextDelta("はじめまして。私は"))
            awaitCancellation()
        }
        x.f.desk.open()
        runCurrent()
        x.llm.replies += flowOf(broken)
        x.f.desk.send("明日の天気は？")
        runCurrent()
        assertEquals(MessageStatus.CUT, x.f.rows.first().status)
        val request = x.llm.requests.last()
        assertFalse("はじめての会話" in request.system.last().text)
        assertEquals(
            listOf(LlmMessage.Role.USER, LlmMessage.Role.ASSISTANT, LlmMessage.Role.USER),
            request.messages.map { it.role }
        )
        assertNull(x.introducedAt)

        val rows = x.f.rows.size
        x.f.clock.advance(1.days)
        x.f.desk.open()
        runCurrent()
        assertEquals(rows, x.f.rows.size)
    }

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：途中まで届いただけの次の日にも、あいさつしないこと。
     * 成功の条件：途中で切れた返事が 1 行だけ残り、次の日に開いても増えない。
     */
    @Test
    fun greeting_cut_isNotRepeatedNextDay() = firstDay { x ->
        x.f.micGranted = false
        x.llm.replies += flowOf(LlmEvent.TextDelta("はじめまして。"), broken)
        x.f.desk.open()
        runCurrent()
        assertEquals(MessageStatus.CUT, x.f.rows.single().status)
        x.f.clock.advance(1.days)
        x.f.desk.open()
        runCurrent()
        assertEquals(1, x.f.rows.size)
    }

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：前から使っている人にはあいさつせず、次の返事で済んだことになること。
     * 成功の条件：開いても何も頼まない。ふつうの返事が届くと日時が入る。
     */
    @Test
    fun open_withOldConversations_doesNotGreet() = firstDay { x ->
        val old = x.f.conversations.currentSession(LocalDate.of(2026, 1, 1)).getOrThrow().id
        x.f.conversations.addMessage(
            NewMessage(
                old,
                x.f.clock.now(),
                Speaker.USER,
                InputKind.TEXT,
                "やあ",
                MessageStatus.OK
            )
        )
        x.f.desk.open()
        runCurrent()
        assertTrue(x.llm.requests.isEmpty())

        x.llm.replies += says("おはよう。")
        x.f.desk.send("おはよう")
        runCurrent()
        assertNotNull(x.introducedAt)
    }

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：あいさつを済ませたことを保存できなければ、次の返事の後に押し直すこと。
     * 成功の条件：保存に時間がかかって返事待ちが消えても押され、失敗したら次の返事で日時が入る。
     */
    @Test
    fun finishIntroduction_isPressedAgainAfterFailure() = firstDay { x ->
        x.f.micGranted = false
        x.f.settings.writeDelay = 3.seconds
        x.llm.replies += says("はじめまして。")
        x.f.desk.open()
        advanceTimeBy(5.seconds)
        assertNull(x.f.state.waiting)
        assertEquals(1, x.remotes.pressed("profile.finish_introduction"))
        assertNull(x.introducedAt)

        x.f.settings.writeDelay = 1.seconds
        x.llm.replies += says("うん。")
        x.f.desk.send("よろしく")
        advanceTimeBy(5.seconds)
        assertEquals(2, x.remotes.pressed("profile.finish_introduction"))
        assertNotNull(x.introducedAt)
    }

    // endregion

    // region AI に送るもの

    /**
     * 番号：TEST-TWIN-09
     * 確かめること：双子の設定が AI への頼みに入り、性格の土台がなければ答えの文が入ること。
     * 成功の条件：設定の塊にキャッシュの印が付き、決めていないものは出ない。名前を決めていなければ、ASTR と名乗る。
     */
    @Test
    fun twinSettings_areSent() = firstDay { x ->
        x.f.micGranted = false
        x.llm.replies += says("はじめまして。")
        x.f.desk.open()
        runCurrent()
        assertTrue("あなたの名前：ASTR" in x.llm.requests.single().system[1].text)

        x.f.settings.clearApiKey()
        x.setTwin(TwinProfile(name = "ルナ", politeness = Politeness.CASUAL, answers = answers))
        runCurrent()
        x.f.settings.failReadApiKey = false
        x.llm.replies += flowOf(broken)
        x.llm.replies += says("うん。")
        x.f.saveKey()
        runCurrent()
        x.f.desk.send("やあ")
        runCurrent()
        val block = x.llm.requests.last().system[1]
        assertTrue(block.cached)
        listOf("ルナ", "タメ口", "話を聞いてほしい", "てきぱき").forEach {
            assertTrue(it, it in block.text)
        }
        listOf("方言", "意見が違うとき", "性格").forEach { assertFalse(it, it in block.text) }

        x.setTwin(TwinProfile(answers = answers, personality = "聞き上手な相棒"))
        x.llm.replies += says("うん。")
        x.f.desk.send("ねえ")
        runCurrent()
        val later = x.llm.requests.last().system[1].text
        assertTrue(later, "聞き上手な相棒" in later && "話を聞いてほしい" !in later)
    }

    /**
     * 番号：TEST-TWIN-09
     * 確かめること：最初のあいさつの頼みが、決まった利用者の文から始まること。
     * 成功の条件：利用者の文が 1 つだけで、指示にはじめての会話であることが入る。次の頼みも利用者の文から始まる。
     */
    @Test
    fun greetingRequest_startsWithUserLine() = firstDay { x ->
        x.f.micGranted = false
        x.llm.replies += says("はじめまして。")
        x.f.desk.open()
        runCurrent()
        val greeting = x.llm.requests.single()
        assertEquals(listOf("（はじめてアプリを開いた）"), greeting.messages.map { it.text })
        assertTrue("はじめての会話" in greeting.system.last().text)

        x.llm.replies += says("うん。")
        x.f.desk.send("よろしく")
        runCurrent()
        val next = x.llm.requests.last()
        assertEquals(LlmMessage.Role.USER, next.messages.first().role)
        assertEquals(3, next.messages.size)
        assertFalse("はじめての会話" in next.system.last().text)
    }

    /**
     * 番号：TEST-TWIN-09
     * 確かめること：同意していなければ、返事、要約、性格の土台のどれでも AI を呼ばないこと。
     * 成功の条件：要約に回すだけの往復があっても、AI への頼みが 1 つもない。
     */
    @Test
    fun withoutConsent_neverCallsAi() = firstDay { x ->
        x.f.settings.update {
            it.copy(
                setup = SetupProgress(),
                twin = TwinProfile(answers = answers),
                recentHistoryTurns = 1,
                summaryBatchTurns = 1
            )
        }
        runCurrent()
        repeat(4) {
            x.f.desk.send("やあ")
            runCurrent()
        }
        assertEquals(FailureCause.API_KEY_REJECTED, x.f.rows.last().failure)
        assertTrue(x.llm.requests.isEmpty())
    }

    // endregion

    // region 性格の土台

    /**
     * 番号：TEST-TWIN-10
     * 確かめること：答えがあると性格の土台を頼んで保存し、使ったトークン数と呼び出しを残すこと。
     * 成功の条件：頼みに答えが入り、土台が保存される。用途は PERSONALITY。関係のない設定を変えても頼まない。
     */
    @Test
    fun personality_isMadeOnce() = firstDay { x ->
        x.llm.replies += says("聞き上手で、", "てきぱき話す。")
        x.remotes.user.answerPersonality(answers)
        runCurrent()
        assertEquals("聞き上手で、てきぱき話す。", x.personality)
        val asked = x.llm.requests.single().messages.single().text
        assertTrue(asked, "話を聞いてほしい" in asked && "てきぱき" in asked)
        assertEquals(1, x.remotes.pressed("profile.save_personality"))
        assertEquals(UsagePurpose.PERSONALITY, x.usage.records.single().purpose)

        x.remotes.user.setMonthlyBudget(700)
        runCurrent()
        assertEquals(1, x.llm.requests.size)
    }

    /**
     * 番号：TEST-TWIN-10
     * 確かめること：失敗したら、組が変わったときにだけ頼み直すこと。
     * 成功の条件：失敗の後、関係のない設定では頼まず、API キーを入れ直すと頼んで保存する。
     */
    @Test
    fun personality_failure_isRetriedOnNextTrigger() = firstDay { x ->
        x.llm.replies += flowOf(broken)
        x.remotes.user.answerPersonality(answers)
        runCurrent()
        x.remotes.user.setMonthlyBudget(700)
        runCurrent()
        assertEquals(1, x.llm.requests.size)
        assertNull(x.personality)

        x.llm.replies += says("聞き上手。")
        x.f.settings.clearApiKey()
        runCurrent()
        x.f.saveKey()
        runCurrent()
        assertEquals("聞き上手。", x.personality)
    }

    /**
     * 番号：TEST-TWIN-10
     * 確かめること：読んでいる間に答え直したら、新しい答えで頼み直すこと。
     * 成功の条件：前の頼みは止まり、新しい答えの土台だけが残る。
     */
    @Test
    fun personality_answersChanged_asksAgain() = firstDay { x ->
        x.llm.replies += flow {
            delay(5.seconds)
            emit(LlmEvent.TextDelta("古い"))
            emit(done)
        }
        x.remotes.user.answerPersonality(answers)
        runCurrent()
        x.llm.replies += says("新しい")
        x.remotes.user.answerPersonality(answers.copy(worry = 2))
        advanceTimeBy(10.seconds)
        assertEquals("新しい", x.personality)
        assertTrue("はっきり言ってほしい" in x.llm.requests.last().messages.single().text)
        assertEquals(1, x.remotes.pressed("profile.save_personality"))
    }

    /**
     * 番号：TEST-TWIN-10
     * 確かめること：空の文は保存せず、アプリが動き出したときに頼み直すこと。
     * 成功の条件：空の文では F-012 が押されない。答えだけがある状態で動き出すと、頼んで保存する。
     */
    @Test
    fun personality_blank_isRetriedAtStart() = runTest {
        val x = Fixture(backgroundScope)
        x.f.saveKey()
        x.setTwin(TwinProfile(answers = answers))
        x.llm.replies += says(" ")
        x.agent.start()
        runCurrent()
        assertEquals(1, x.llm.requests.size)
        assertEquals(0, x.remotes.pressed("profile.save_personality"))

        val next = Fixture(backgroundScope)
        next.f.saveKey()
        next.setTwin(TwinProfile(answers = answers))
        next.llm.replies += says("聞き上手。")
        next.agent.start()
        runCurrent()
        assertEquals("聞き上手。", next.personality)
    }

    /**
     * 番号：TEST-TWIN-10
     * 確かめること：文が届いた後に組が変わっても、F-012 が最後まで行われること。
     * 成功の条件：保存を待つ間に API キーを消しても、土台が保存される。
     */
    @Test
    fun personality_savingIsNotCancelled() = firstDay { x ->
        x.llm.replies += says("聞き上手。")
        x.remotes.user.answerPersonality(answers)
        x.f.settings.writeDelay = 1.seconds
        runCurrent()
        assertNull(x.personality)
        x.f.settings.clearApiKey()
        advanceTimeBy(2.seconds)
        assertEquals("聞き上手。", x.personality)
    }

    // endregion
}
