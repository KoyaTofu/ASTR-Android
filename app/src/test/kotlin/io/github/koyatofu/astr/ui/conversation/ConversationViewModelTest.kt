package io.github.koyatofu.astr.ui.conversation

import io.github.koyatofu.astr.core.ai.ApiKey
import io.github.koyatofu.astr.core.ai.ApiKeyCheck
import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.voice.Heard
import io.github.koyatofu.astr.core.voice.HearingProblem
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.NewMessage
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.memory.MemoryCategory
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.frontdesk.Activity
import io.github.koyatofu.astr.frontdesk.DeskFixture
import io.github.koyatofu.astr.frontdesk.Notice
import io.github.koyatofu.astr.remote.RemoteFixture
import io.github.koyatofu.astr.ui.TRY_AGAIN
import java.time.YearMonth
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {
    private val main = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private class Fixture(scope: CoroutineScope) {
        val f = DeskFixture(scope)
        val remotes = RemoteFixture(f.clock, f.settings, mode = f.mode)
        val events = remotes.events
        val vm = ConversationViewModel(
            remotes.user,
            remotes.profile,
            remotes.quiet,
            remotes.savedKey,
            remotes.alarms,
            remotes.memory,
            f.gate,
            f.conversations,
            f.settings,
            f.desk,
            f.clock,
            { f.zone },
            scope
        )
        val ui get() = vm.uiState.value
    }

    private fun screenTest(body: suspend TestScope.(Fixture) -> Unit) = runTest(main) {
        val fixture = Fixture(backgroundScope)
        fixture.vm.onStart()
        runCurrent()
        body(fixture)
    }

    // region API キーの確認と、声を外に出す確認

    /**
     * 番号：TEST-CONV-78
     * 確かめること：開いたときの API キーの確認が、会話の画面に出て、片付くこと。
     * 成功の条件：確かめている間、使える、確かめられない、使えないが分かれる。使えないときだけ、閉じるまで残る。
     * 入れ直したキーには、前のキーの結果を出さない。
     */
    @Test
    fun keyCheck_isShownThenCleared() = screenTest { x ->
        val llm = x.remotes.llm
        x.f.saveKey()
        x.f.settings.saveApiKey("sk-ant-1111")
        x.remotes.user.loadProfile()
        llm.delay = 2.seconds
        val check = launch { x.events.checkApiKey() }
        runCurrent()
        assertEquals(KeyLine.CHECKING, x.ui.keyLine)
        advanceTimeBy(2.seconds)
        runCurrent()
        check.join()
        assertEquals(KeyLine.USABLE, x.ui.keyLine)
        advanceTimeBy(5.seconds)
        assertNull(x.ui.keyLine)

        llm.delay = 0.seconds
        llm.result = ApiKeyCheck.Invalid(LlmFailure(FailureCause.NO_NETWORK, "切れている"))
        x.events.checkApiKey()
        runCurrent()
        assertEquals(KeyLine.UNCHECKED, x.ui.keyLine)
        llm.result = ApiKeyCheck.Invalid(LlmFailure(FailureCause.API_KEY_REJECTED, "401"))
        x.events.checkApiKey()
        advanceTimeBy(1.minutes)
        assertEquals(KeyLine.REJECTED, x.ui.keyLine)

        llm.result = ApiKeyCheck.Valid
        x.remotes.user.clearApiKey()
        x.remotes.user.saveApiKey(ApiKey("sk-ant-2222"))
        runCurrent()
        assertNull(x.ui.keyLine)
    }

    /**
     * 番号：TEST-CONV-80
     * 確かめること：聞き取り中に端末の中ではできないと分かっても、聞くまで外に送らず、よければ聞き直すこと。
     * 成功の条件：声の会話が終わって窓が出る。よいと答えると、また聞き始める。設定でだめに戻すと、次は始まらない。
     */
    @Test
    fun voiceOutside_foundWhileListening() = screenTest { x ->
        x.f.saveKey()
        x.vm.onStartVoice()
        runCurrent()
        assertTrue(x.f.ears.open)
        x.f.ears.worksInside = false
        x.f.ears.hear(Heard.Failed(HearingProblem.LEAVES_DEVICE))
        runCurrent()
        assertFalse(x.f.ears.open)
        assertFalse(x.ui.desk.inVoice)
        assertTrue(x.ui.askingVoice)
        x.vm.onVoiceAnswer(true)
        runCurrent()
        assertTrue(x.f.ears.open)

        x.vm.onEndVoice()
        x.remotes.user.setVoiceOutside(false)
        x.vm.onStartVoice()
        runCurrent()
        assertFalse(x.f.ears.open)
        assertEquals(Notice.VOICE_LEAVES_DEVICE, x.ui.desk.notice)
    }

    /**
     * 番号：TEST-CONV-80
     * 確かめること：声を端末の外に送る前に 1 回だけ聞き、断られたら文字だけにすること。
     * 成功の条件：答えるまでマイクは開かない。断ると次は窓でなく案内が出て、選び直せる。よければ話し始め、もう聞かない。
     */
    @Test
    fun voiceOutside_isAskedOnce() = screenTest { x ->
        x.f.saveKey()
        x.f.ears.worksInside = false
        x.vm.onStartVoice()
        runCurrent()
        assertTrue(x.ui.askingVoice)
        assertEquals(0, x.f.ears.opened)
        x.vm.onVoiceAnswer(false)
        runCurrent()
        assertFalse(x.ui.askingVoice)
        assertNull(x.ui.desk.notice)

        x.vm.onStartVoice()
        runCurrent()
        assertFalse(x.ui.askingVoice)
        assertEquals(Notice.VOICE_LEAVES_DEVICE, x.ui.desk.notice)
        assertEquals(0, x.f.ears.opened)
        x.vm.onAskVoice()
        assertTrue(x.ui.askingVoice)
        x.vm.onVoiceAnswer(true)
        runCurrent()
        assertTrue(x.f.ears.open)
        x.vm.onEndVoice()
        x.vm.onStartVoice()
        runCurrent()
        assertFalse(x.ui.askingVoice)
        assertTrue(x.f.ears.open)
    }

    // endregion

    // region 忘れる確認

    /**
     * 番号：TEST-MEM-13
     * 確かめること：確認待ちの記憶が窓に出て、「忘れる」「やめる」が効くこと。
     * 成功の条件：押すと窓が消える。2 分を過ぎても消える。置き換わった記憶は、前の番号では消えない。
     */
    @Test
    fun pendingForget_isShownAndSettled() = screenTest { x ->
        val ai = x.remotes.toolbox
        val memories = x.remotes.memories
        listOf("一", "二").forEach { memories.add(MemoryCategory.BASIC, it, x.f.clock.now()) }
        suspend fun forget(id: Long) = ai.run(
            LlmEvent.ToolCall(
                "1",
                "forget",
                buildJsonObject {
                    putJsonArray("memory_ids") { add(id) }
                }
            )
        )
        forget(1)
        runCurrent()
        assertEquals("一", x.ui.pendingForget?.items?.single()?.text)
        x.vm.onKeepMemory()
        runCurrent()
        assertNull(x.ui.pendingForget)

        forget(1)
        val shown = checkNotNull(x.remotes.memory.state.pending).id
        forget(2)
        x.vm.onForget(shown)
        runCurrent()
        assertEquals("できなかったよ（確認しているものが変わった）", x.ui.problem)
        assertEquals("二", x.ui.pendingForget?.items?.single()?.text)
        x.vm.onForget(checkNotNull(x.ui.pendingForget).id)
        runCurrent()
        assertNull(x.ui.problem)
        assertNull(x.ui.pendingForget)
        assertEquals(listOf("一"), memories.texts)

        forget(1)
        runCurrent()
        assertNotNull(x.ui.pendingForget)
        x.f.clock.advance(2.minutes + 1.seconds)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertNull(x.ui.pendingForget)
        assertEquals(listOf("一"), memories.texts)
    }

    // endregion

    // region 入力欄

    /**
     * 番号：TEST-CONV-59
     * 確かめること：送れなかった文字は入力欄に残り、送れたら空になること。
     * 成功の条件：API キーがないと片付けの合図が出ず、送れたら送った文字が合図に出て、片付けると消える。
     */
    @Test
    fun send_clearsInputOnlyWhenAccepted() = screenTest { x ->
        x.vm.onSend("こんにちは")
        runCurrent()
        assertNull(x.ui.sentText)
        assertEquals(Notice.NO_API_KEY, x.ui.desk.notice)

        x.f.saveKey()
        x.vm.onSend("こんにちは")
        runCurrent()
        assertEquals("こんにちは", x.ui.sentText)
        assertEquals(listOf("こんにちは", ""), x.ui.bubbles.map { it.text })
        x.vm.onInputCleared()
        assertNull(x.ui.sentText)
    }

    /**
     * 番号：TEST-CONV-59
     * 確かめること：「送る」を続けて押しても、同じ発言が 2 回入らないこと。
     * 成功の条件：送っている間の 2 回目は無視され、発言は 1 つだけになる。
     */
    @Test
    fun send_twice_sendsOnce() = screenTest { x ->
        x.f.saveKey()
        x.f.conversations.writeDelay = 1.seconds
        x.vm.onSend("こんにちは")
        runCurrent()
        assertTrue(x.ui.sending)
        x.vm.onSend("こんにちは")
        advanceTimeBy(5.seconds)
        runCurrent()

        assertFalse(x.ui.sending)
        assertEquals(listOf("こんにちは", ""), x.ui.bubbles.map { it.text })
    }

    // endregion

    // region 画面の状態

    /**
     * 番号：TEST-CONV-60
     * 確かめること：案内、AI 不調、目安額の知らせが、画面の状態に出ること。
     * 成功の条件：窓口係と設定の機能の状態がそのまま出て、閉じると消える。
     */
    @Test
    fun notices_appearAndClose() = screenTest { x ->
        x.f.saveKey()
        repeat(2) {
            x.vm.onSend("聞いて")
            runCurrent()
            x.f.desk.failReply(x.f.replyId, FailureCause.UNAVAILABLE)
        }
        x.f.micGranted = false
        x.vm.onStartVoice()
        x.events.showBudgetNotice(YearMonth.of(2027, 1), 80)
        runCurrent()
        assertTrue(x.ui.desk.aiTrouble)
        assertEquals(Notice.MIC_PERMISSION, x.ui.desk.notice)
        assertEquals(BudgetNotice.NEAR, x.ui.budgetNotice)

        x.vm.onDismissNotice()
        x.vm.onDismissBudgetNotice()
        runCurrent()
        assertNull(x.ui.desk.notice)
        assertNull(x.ui.budgetNotice)
    }

    /**
     * 番号：TEST-CONV-60
     * 確かめること：届いている途中の返事と、失敗した返事の「もう一度送る」が画面に出ること。
     * 成功の条件：待つ間は届いた文字が最後の吹き出しに出て、失敗すると最後の返事だけに送り直しが付く。
     */
    @Test
    fun bubbles_showPartialReplyAndRetry() = screenTest { x ->
        x.f.saveKey()
        x.vm.onSend("聞いて")
        runCurrent()
        x.f.desk.addSentence(x.f.replyId, "それは。")
        runCurrent()
        assertEquals("それは。", x.ui.bubbles.last().text)
        assertFalse(x.ui.bubbles.last().canRetry)
        x.f.desk.finishReply(x.f.replyId)

        x.vm.onSend("次")
        runCurrent()
        x.f.desk.failReply(x.f.replyId, FailureCause.UNAVAILABLE)
        runCurrent()
        assertEquals(listOf(false, false, false, true), x.ui.bubbles.map { it.canRetry })

        x.vm.onRetry()
        runCurrent()
        assertEquals(Activity.THINKING, x.ui.desk.activity)
        assertFalse(x.ui.bubbles.any { it.canRetry })
    }

    /**
     * 番号：TEST-CONV-60
     * 確かめること：マイクが開いている間だけ「マイク使用中」が出ること。
     * 成功の条件：聞いている間は true、発言が届いて閉じると false。
     */
    @Test
    fun microphoneInUse_followsGate() = screenTest { x ->
        x.f.saveKey()
        x.vm.onStartVoice()
        runCurrent()
        assertTrue(x.ui.microphoneInUse)

        x.f.ears.hear(Heard.Utterance("おはよう"))
        runCurrent()
        assertFalse(x.ui.microphoneInUse)
    }

    // endregion

    // region 前のやりとり

    /**
     * 番号：TEST-CONV-72
     * 確かめること：前のやりとりが今日の会話の上に並び、日の変わり目に日付が付くこと。
     * 成功の条件：10 往復だけ出る。返事待ちの行と「もう一度送る」は出ない。前のやりとりがなければ、日付も出ない。
     */
    @Test
    fun earlierTalks_areShownAboveToday() = runTest(main) {
        val x = Fixture(backgroundScope)
        x.f.saveKey()
        x.vm.onStart()
        runCurrent()
        assertTrue(x.ui.rows.isEmpty())
        val first = checkNotNull(x.ui.desk.sessionId)
        suspend fun add(text: String, speaker: Speaker, status: MessageStatus) =
            x.f.conversations.addMessage(
                NewMessage(first, x.f.clock.now(), speaker, InputKind.TEXT, text, status)
            )
        (1..11).forEach { add("発言 $it", Speaker.USER, MessageStatus.OK) }
        add("失敗した返事", Speaker.AI, MessageStatus.FAILED)
        add("", Speaker.AI, MessageStatus.PENDING)
        runCurrent()
        assertTrue(x.ui.rows.none { it is ChatRow.Day })

        val date = x.f.conversations.sessions.value.single().sessionDate
        x.f.clock.advance(1.days)
        x.vm.onStart()
        runCurrent()
        val talks = (2..11).map { "発言 $it" } + "失敗した返事"
        assertEquals(listOf(date, null), x.ui.rows.filterIsInstance<ChatRow.Day>().map { it.date })
        assertEquals(ChatRow.TODAY, x.ui.rows.last())
        val shown = x.ui.rows.filterIsInstance<ChatRow.Talk>().map { it.bubble }
        assertEquals(talks, shown.map { it.text })
        assertTrue(shown.none { it.canRetry })

        x.vm.onSend("今日の発言")
        runCurrent()
        val today = x.ui.rows.dropWhile { it != ChatRow.TODAY }.drop(1)
        assertEquals("今日の発言", (today.first() as ChatRow.Talk).bubble.text)
        assertEquals(x.ui.rows.size, x.ui.rows.map { it.key }.toSet().size)
    }

    // endregion

    // region 聞かないモード

    /**
     * 番号：TEST-QUIET-14
     * 確かめること：聞かないモード中に「話す」を押すと、確認の後に、解除して話し始めること。
     * 成功の条件：「やめる」なら聞かないまま。OK なら案内が消え、聞き取り中になる。窓口係の案内は残らない。
     */
    @Test
    fun startVoice_releasesQuietMode() = screenTest { x ->
        x.f.saveKey()
        x.events.syncQuietMode()
        x.vm.onStartQuiet(QuietLength.For(30.minutes))
        runCurrent()
        assertFalse(checkNotNull(x.ui.quiet).byTimetable)
        assertNotNull(x.ui.quiet?.until)

        x.vm.onStartVoice()
        runCurrent()
        assertEquals(QuietAsk.TALK, x.ui.quietAsk)
        assertNull(x.ui.desk.notice)
        x.vm.onKeepQuiet()
        runCurrent()
        assertNull(x.ui.quietAsk)
        assertEquals(Activity.IDLE, x.ui.desk.activity)
        assertNotNull(x.ui.quiet)

        x.vm.onStartVoice()
        runCurrent()
        x.vm.onConfirmRelease()
        runCurrent()
        assertNull(x.ui.quiet)
        assertNull(x.ui.quietAsk)
        assertEquals(Activity.LISTENING, x.ui.desk.activity)

        x.vm.onStartQuiet(QuietLength.Forever)
        runCurrent()
        assertEquals(Activity.IDLE, x.ui.desk.activity)
        assertEquals(QuietBanner(null, byTimetable = false), x.ui.quiet)
        x.vm.onReleaseQuiet()
        runCurrent()
        assertNull(x.ui.quiet)
    }

    /**
     * 番号：TEST-QUIET-19
     * 確かめること：「ずっと」「何分間」「何時まで」が、それぞれ正しい終わる時刻で始まること。
     * 成功の条件：何分間は今からの長さ、何時までは次に来るその時刻。今と同じか過ぎた時刻は、明日になる。
     */
    @Test
    fun startQuiet_threeWays() = screenTest { x ->
        x.events.syncQuietMode()
        val now = x.f.clock.now()
        val local = now.toJavaInstant().atZone(x.f.zone)
        fun start(length: QuietLength): Instant? {
            x.vm.onStartQuiet(length)
            runCurrent()
            assertNotNull(x.ui.quiet)
            val until = x.remotes.quiet.state.until
            x.vm.onReleaseQuiet()
            runCurrent()
            assertNull(x.ui.quiet)
            return until
        }

        assertNull(start(QuietLength.Forever))
        assertEquals(now + 140.minutes, start(QuietLength.For(2.hours + 20.minutes)))
        val time = local.toLocalTime()
        assertEquals(now + 1.minutes, start(QuietLength.Until(time.plusMinutes(1))))
        assertEquals(now + 1.days, start(QuietLength.Until(time)))
        assertEquals(now + 1.days - 1.minutes, start(QuietLength.Until(time.minusMinutes(1))))
    }

    /**
     * 番号：TEST-QUIET-14
     * 確かめること：時間割の聞かない時間の中でも、確認の後に解除できること。
     * 成功の条件：「解除」も「話す」も確認が出て、押すまでは聞かないまま。「話す」に OK なら聞き取り中になる。
     */
    @Test
    fun quietTime_isReleasedAfterAsking() = screenTest { x ->
        x.f.saveKey()
        x.remotes.quietParts.addQuietTime("00:00", "23:59")
        x.events.syncQuietMode()
        runCurrent()
        assertTrue(checkNotNull(x.ui.quiet).byTimetable)
        x.vm.onReleaseQuiet()
        runCurrent()
        assertEquals(QuietAsk.RELEASE, x.ui.quietAsk)
        assertEquals(AstrMode.QUIET, x.f.mode.current())
        x.vm.onConfirmRelease()
        runCurrent()
        assertNull(x.ui.quiet)
        assertEquals(Activity.IDLE, x.ui.desk.activity)

        x.vm.onStartQuiet(QuietLength.Forever)
        x.vm.onStartVoice()
        runCurrent()
        assertEquals(QuietAsk.TALK, x.ui.quietAsk)
        assertEquals(Activity.IDLE, x.ui.desk.activity)
        x.vm.onConfirmRelease()
        runCurrent()
        assertEquals(Activity.LISTENING, x.ui.desk.activity)
        assertNull(x.ui.problem)
    }

    /**
     * 番号：TEST-QUIET-14
     * 確かめること：始めるのも解除するのも、失敗したらやり直しを頼むこと。
     * 成功の条件：聞かないままで、「もう一回やって」と出る。解除できていなければ、話し始めない。
     */
    @Test
    fun quietFailure_asksToTryAgain() = screenTest { x ->
        x.f.saveKey()
        x.events.syncQuietMode()
        x.remotes.quietParts.saved.failWrites = true
        x.vm.onStartQuiet(QuietLength.Forever)
        advanceTimeBy(1.seconds)
        assertEquals(TRY_AGAIN, x.ui.problem)
        x.vm.onDismissProblem()
        x.vm.onStartVoice()
        runCurrent()
        x.vm.onConfirmRelease()
        advanceTimeBy(1.seconds)
        assertEquals(TRY_AGAIN, x.ui.problem)
        assertEquals(Activity.IDLE, x.ui.desk.activity)
        assertNotNull(x.ui.quiet)
    }

    // endregion

    // region タイマー

    /**
     * 番号：TEST-TIMER-09
     * 確かめること：会話の画面に、残り時間、鳴っている印、権限の案内が出ること。
     * 成功の条件：残り時間が進み、時刻が来ると鳴っている印になり、止めると消える。
     */
    @Test
    fun timers_areShown() = screenTest { x ->
        val ai = x.remotes.toolbox
        x.remotes.quietParts.waker.exact = false
        val start = LlmEvent.ToolCall("1", "start_timer", buildJsonObject { put("seconds", 65) })
        ai.run(start)
        runCurrent()
        assertTrue(x.ui.needsExactAlarm)
        x.remotes.quietParts.waker.exact = true
        ai.run(start)
        runCurrent()
        assertFalse(x.ui.needsExactAlarm)
        assertEquals(listOf("01:05"), x.ui.timers.map { it.remaining })

        x.f.clock.advance(5.seconds)
        advanceTimeBy(1.seconds)
        runCurrent()
        assertEquals(listOf("01:00"), x.ui.timers.map { it.remaining })

        x.f.clock.advance(60.seconds)
        x.remotes.timerParts.ringer.ring()
        x.events.syncTimers()
        runCurrent()
        assertEquals(listOf(null), x.ui.timers.map { it.remaining })
        x.remotes.timerParts.saved.failRemoves = true
        x.vm.onStopTimer(x.ui.timers.single().id)
        runCurrent()
        assertEquals(TRY_AGAIN, x.ui.problem)
        x.remotes.timerParts.saved.failRemoves = false
        x.events.syncTimers()
        runCurrent()
        assertTrue(x.ui.timers.isEmpty())
        assertFalse(x.remotes.timerParts.ringer.state.value)
    }

    // endregion
}
