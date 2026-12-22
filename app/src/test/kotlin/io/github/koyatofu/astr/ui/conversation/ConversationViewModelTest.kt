package io.github.koyatofu.astr.ui.conversation

import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.voice.Heard
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.frontdesk.Activity
import io.github.koyatofu.astr.frontdesk.DeskFixture
import io.github.koyatofu.astr.frontdesk.Notice
import io.github.koyatofu.astr.remote.EventRemote
import io.github.koyatofu.astr.remote.UserRemote
import java.time.YearMonth
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val profile = TwinProfileFeature(f.settings, FakeLlmClient(), f.clock)
        val log = CallLog(capacity = 10)
        val events = EventRemote(profile, log, f.clock)
        val vm = ConversationViewModel(
            UserRemote(profile, log, f.clock),
            profile,
            f.gate,
            f.conversations,
            f.desk,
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
}
