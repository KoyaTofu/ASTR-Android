package io.github.koyatofu.astr.frontdesk

import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.FallbackLines
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.voice.Heard
import io.github.koyatofu.astr.core.voice.HearingProblem
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.Speaker
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TwinFrontDeskTest {
    private fun deskTest(body: suspend Scene.() -> Unit) = runTest {
        val fixture = DeskFixture(backgroundScope)
        fixture.saveKey()
        fixture.desk.open()
        Scene(this, fixture).body()
    }

    private class Scene(val test: TestScope, val f: DeskFixture) {
        val desk = f.desk

        fun pass(seconds: Double) {
            test.advanceTimeBy((seconds * 1000).toLong().milliseconds)
            test.runCurrent()
        }

        fun hear(heard: Heard) {
            f.ears.hear(heard)
            test.runCurrent()
        }

        /** 声の会話を始めて [text] と話し、返事を待つところまで進める。 */
        suspend fun talk(text: String = "おはよう"): Long {
            if (!f.state.inVoice) desk.startVoice()
            test.runCurrent()
            hear(Heard.Utterance(text))
            return f.replyId
        }
    }

    // region 声の会話の流れ

    /**
     * 番号：TEST-CONV-01
     * 確かめること：声の会話を始めると聞き取り中になり、発言が入ると考え中になること。
     * 成功の条件：マイクが開いて途中の文字が状態に出て、発言の後はマイクが閉じ、発言と返事待ちの行が残る。
     */
    @Test
    fun startVoice_thenUtterance_listensThenThinks() = deskTest {
        assertEquals(Receipt.Done(Unit), desk.startVoice())
        test.runCurrent()
        assertEquals(Activity.LISTENING, f.state.activity)
        assertTrue(f.ears.open)

        hear(Heard.Partial("おは"))
        assertEquals("おは", f.state.hearing)

        hear(Heard.Utterance("おはよう"))
        assertEquals(Activity.THINKING, f.state.activity)
        assertNull(f.state.hearing)
        assertFalse(f.ears.open)
        assertEquals(listOf("おはよう", ""), f.rows.map { it.text })
        assertEquals(listOf(MessageStatus.OK, MessageStatus.PENDING), f.rows.map { it.status })
        assertEquals(listOf(InputKind.VOICE, InputKind.VOICE), f.rows.map { it.input })
    }

    /**
     * 番号：TEST-CONV-02
     * 確かめること：返事が終わり読み上げが終わると、声の会話中なら聞き取り中に戻ること。
     * 成功の条件：読み上げ中はマイクが閉じていて、読み終えると開く。議事録には全文が残る。
     */
    @Test
    fun finishReply_afterSpeaking_listensAgain() = deskTest {
        val id = talk()
        desk.addSentence(id, "おはよう。")
        desk.addSentence(id, "よく眠れた？")
        desk.finishReply(id)
        test.runCurrent()
        assertEquals(Activity.SPEAKING, f.state.activity)
        assertFalse(f.ears.open)

        pass(2.1)

        assertEquals(listOf("おはよう。", "よく眠れた？"), f.mouth.spoken)
        assertEquals(Activity.LISTENING, f.state.activity)
        assertTrue(f.ears.open)
        assertEquals("おはよう。よく眠れた？", f.rows.last().text)
        assertEquals(MessageStatus.OK, f.rows.last().status)
    }

    /**
     * 番号：TEST-CONV-02
     * 確かめること：届いた文を読み終えても、返事が途中ならマイクを開けないこと。
     * 成功の条件：読み終えた後は考え中で、次の文が届くとまた話し中になる。
     */
    @Test
    fun spokenBeforeReplyEnds_waitsWithoutListening() = deskTest {
        val id = talk()
        desk.addSentence(id, "えっとね。")
        pass(1.1)
        assertEquals(Activity.THINKING, f.state.activity)
        assertFalse(f.ears.open)

        desk.addSentence(id, "そうだな。")
        test.runCurrent()
        assertEquals(Activity.SPEAKING, f.state.activity)
    }

    /**
     * 番号：TEST-CONV-03
     * 確かめること：聞き始めて 10 秒発言がないと、待機中に戻ること。
     * 成功の条件：音声認識が途中で諦めても 10 秒までは聞き直し、10 秒で声の会話が終わる。
     */
    @Test
    fun silence_tenSeconds_endsVoice() = deskTest {
        desk.startVoice()
        pass(5.0)
        hear(Heard.Silence)
        pass(1.0)
        assertTrue(f.ears.open)
        assertEquals(2, f.ears.opened)

        pass(3.9)
        assertTrue(f.state.inVoice)
        pass(0.2)
        assertEquals(Activity.IDLE, f.state.activity)
        assertFalse(f.state.inVoice)
        assertFalse(f.ears.open)
        assertNull(f.state.notice)
    }

    /**
     * 番号：TEST-CONV-04
     * 確かめること：読み上げ中に止めると、読み上げが止まり聞き取り中になること。
     * 成功の条件：残りの文は読まれず、返事の続きは文字で受け取り、議事録に全文が残る。
     */
    @Test
    fun stopSpeaking_stopsVoiceAndKeepsText() = deskTest {
        val id = talk()
        desk.addSentence(id, "一つ目。")
        desk.addSentence(id, "二つ目。")
        pass(0.5)

        assertEquals(Receipt.Done(Unit), desk.stopSpeaking())
        test.runCurrent()
        assertEquals(Activity.LISTENING, f.state.activity)
        desk.addSentence(id, "三つ目。")
        desk.finishReply(id)
        pass(5.0)

        assertEquals(emptyList<String>(), f.mouth.spoken)
        assertEquals("一つ目。二つ目。三つ目。", f.rows.last().text)
        assertEquals(Activity.LISTENING, f.state.activity)
        assertTrue(desk.stopSpeaking() is Receipt.Rejected)
    }

    /**
     * 番号：TEST-CONV-32
     * 確かめること：入力欄に送っていない文字がある間は、10 秒の無言でも聞くのをやめないこと。
     * 成功の条件：文字がある間は聞き続け、欄が空になってから 10 秒で終わる。
     */
    @Test
    fun draft_keepsListening() = deskTest {
        desk.startVoice()
        desk.setDraftPresent(true)
        pass(30.0)
        assertTrue(f.ears.open)

        desk.setDraftPresent(false)
        pass(9.9)
        assertTrue(f.ears.open)
        pass(0.2)
        assertFalse(f.state.inVoice)
    }

    /**
     * 番号：TEST-CONV-32
     * 確かめること：10 秒たつ前に入力欄を空にすると、そこから 10 秒を数え直すこと。
     * 成功の条件：9 秒で空にすると、19 秒までは聞き続ける。
     */
    @Test
    fun draftCleared_beforeLimit_restartsCount() = deskTest {
        desk.startVoice()
        desk.setDraftPresent(true)
        pass(9.0)
        desk.setDraftPresent(false)
        pass(9.9)
        assertTrue(f.ears.open)
        pass(0.2)
        assertFalse(f.state.inVoice)
    }

    /**
     * 番号：TEST-CONV-70
     * 確かめること：文字の返事を待つ間に声の会話を始めると、その返事を声で受け取ること。
     * 成功の条件：始めてもマイクは開かず、届いた返事を読み上げてから聞き始める。
     */
    @Test
    fun startVoice_whileWaiting_speaksReplyFirst() = deskTest {
        desk.send("聞いて")
        assertEquals(Receipt.Done(Unit), desk.startVoice())
        test.runCurrent()
        assertEquals(Activity.THINKING, f.state.activity)
        assertFalse(f.ears.open)

        desk.addSentence(f.replyId, "はい。")
        desk.finishReply(f.replyId)
        pass(1.1)
        assertEquals(listOf("はい。"), f.mouth.spoken)
        assertTrue(f.ears.open)
    }

    // endregion

    // region 文字の発言

    /**
     * 番号：TEST-CONV-05
     * 確かめること：声の会話中でないとき、テキストの発言への返事は読み上げないこと。
     * 成功の条件：返事が議事録に残り、読み上げは始まらず、待機中に戻る。
     */
    @Test
    fun send_withoutVoice_isNotSpoken() = deskTest {
        desk.send(" 元気？ ")
        desk.addSentence(f.replyId, "元気だよ。")
        assertEquals("元気だよ。", f.state.waiting?.text)
        desk.finishReply(f.replyId)
        pass(1.0)

        assertEquals(listOf("元気？", "元気だよ。"), f.rows.map { it.text })
        assertEquals(emptyList<String>(), f.mouth.started)
        assertEquals(Activity.IDLE, f.state.activity)
    }

    /**
     * 番号：TEST-CONV-06
     * 確かめること：声の会話中にテキストを送ると、返事を読み上げ、また聞き始めること。
     * 成功の条件：送るとマイクが閉じ、返事が読まれ、その後にマイクが開く。
     */
    @Test
    fun send_inVoice_isSpokenAndListensAgain() = deskTest {
        desk.startVoice()
        test.runCurrent()
        desk.send("これを読んで")
        assertFalse(f.ears.open)

        desk.addSentence(f.replyId, "読んだよ。")
        desk.finishReply(f.replyId)
        pass(1.1)

        assertEquals(listOf("読んだよ。"), f.mouth.spoken)
        assertTrue(f.ears.open)
    }

    /**
     * 番号：TEST-CONV-07
     * 確かめること：声とテキストの発言が、同じ会話セッションに順に入ること。
     * 成功の条件：会話セッションは 1 つで、発言と返事が順に並び、声か文字かが残る。
     */
    @Test
    fun voiceAndText_shareSession() = deskTest {
        val id = talk("声で")
        desk.addSentence(id, "うん。")
        desk.finishReply(id)
        desk.send("文字で")

        assertEquals(1, f.conversations.sessions.value.size)
        assertEquals(listOf("声で", "うん。", "文字で", ""), f.rows.map { it.text })
        assertEquals(InputKind.TEXT, f.rows[2].input)
    }

    /**
     * 番号：TEST-CONV-09
     * 確かめること：日の区切りを過ぎた発言は、新しい会話セッションに入ること。
     * 成功の条件：午前 3 時の発言は前の日の会話セッションに、午前 5 時の発言は新しいほうに入る。
     */
    @Test
    fun send_afterDayBoundary_startsNewSession() = deskTest {
        // 時計の初めは日本時間の 17 時
        f.clock.advance(10.hours)
        desk.send("まだ起きてる")
        desk.failReply(f.replyId, FailureCause.UNAVAILABLE)
        f.clock.advance(2.hours)
        desk.send("おはよう")

        assertEquals(listOf(1L, 1L, 2L, 2L), f.rows.map { it.sessionId })
        assertEquals(2L, f.state.sessionId)
    }

    /**
     * 番号：TEST-CONV-53
     * 確かめること：返事を待つ間に次の発言が来ると、前の返事を閉じ、新しい返事を待つこと。
     * 成功の条件：届いた分がなければ「言い直し」の失敗、あれば「途中」で閉じ、前の返事の続きは断られて読まれない。
     */
    @Test
    fun nextUtterance_closesPreviousReply() = deskTest {
        val first = talk("一回目")
        desk.send("二回目")
        val second = f.replyId
        desk.addSentence(second, "それはね。")
        test.runCurrent()
        desk.send("三回目")

        assertEquals(FailureCause.SUPERSEDED, f.rows[1].failure)
        assertEquals(MessageStatus.CUT, f.rows[3].status)
        assertEquals(FailureCause.SUPERSEDED, f.rows[3].failure)
        assertEquals("それはね。" + FallbackLines.CUT_MARK, f.rows[3].text)
        assertTrue(desk.addSentence(first, "遅い。") is Receipt.Rejected)
        assertTrue(desk.addSentence(second, "遅い。") is Receipt.Rejected)
        pass(3.0)
        assertEquals(emptyList<String>(), f.mouth.spoken)
        assertEquals(Activity.THINKING, f.state.activity)
    }

    /**
     * 番号：TEST-CONV-55
     * 確かめること：「もう一度送る」は、発言を重ねずに返事だけを待ち直すこと。
     * 成功の条件：失敗した後は返事待ちの行だけが増え、失敗した返事がなければ断る。
     */
    @Test
    fun retryLast_waitsWithoutAddingUtterance() = deskTest {
        assertTrue(desk.retryLast() is Receipt.Rejected)
        desk.send("聞いて")
        desk.failReply(f.replyId, FailureCause.UNAVAILABLE)

        assertEquals(Receipt.Done(Unit), desk.retryLast())
        assertEquals(1, f.rows.count { it.speaker == Speaker.USER })
        assertEquals(MessageStatus.PENDING, f.rows.last().status)
        desk.addSentence(f.replyId, "なに？")
        desk.finishReply(f.replyId)
        assertTrue(desk.retryLast() is Receipt.Rejected)
    }

    /**
     * 番号：TEST-CONV-55
     * 確かめること：聞き取り中、ネットなし、API キーなしでも、「もう一度送る」が決まりどおり動くこと。
     * 成功の条件：聞くのをやめて待ち、ネットがなければすぐ予備の文、API キーがなければ断って案内を出す。
     */
    @Test
    fun retryLast_followsConversationRules() = deskTest {
        f.network.isOnline.value = false
        desk.send("聞いて")
        assertEquals(Receipt.Done(Unit), desk.retryLast())
        assertEquals(FailureCause.NO_NETWORK, f.rows.last().failure)
        assertEquals(3, f.rows.size)

        f.network.isOnline.value = true
        desk.startVoice()
        test.runCurrent()
        desk.retryLast()
        assertFalse(f.ears.open)
        assertEquals(Activity.THINKING, f.state.activity)
        desk.failReply(f.replyId, FailureCause.UNAVAILABLE)

        f.settings.failReadApiKey = true
        assertTrue(desk.retryLast() is Receipt.Rejected)
        assertEquals(Notice.NO_API_KEY, f.state.notice)
    }

    // endregion

    // region 会話の終わり

    /**
     * 番号：TEST-CONV-08
     * 確かめること：T-1 で声の会話が終わり、寝る意思が状態に出ること。会話セッションは続くこと。
     * 成功の条件：あいさつを読み終えてから終わり、マイクは開かない。次の発言で寝る意思が消え、同じ会話セッションに入る。
     */
    @Test
    fun endConversation_leavesAfterGreeting() = deskTest {
        val id = talk("おやすみ")
        desk.addSentence(id, "おやすみ。")
        desk.endConversation(id, sleep = true)
        desk.finishReply(id)
        test.runCurrent()
        assertEquals(Activity.SPEAKING, f.state.activity)

        pass(1.1)
        assertEquals(listOf("おやすみ。"), f.mouth.spoken)
        assertFalse(f.state.inVoice)
        assertEquals(1, f.ears.opened)
        assertEquals(true, f.state.sleepIntent)

        desk.send("やっぱり起きてる")
        assertNull(f.state.sleepIntent)
        assertEquals(1, f.conversations.sessions.value.size)
    }

    /**
     * 番号：TEST-CONV-54
     * 確かめること：声の会話をやめると、マイクも読み上げも止まり、届く途中の返事は文字で残ること。
     * 成功の条件：聞き取り中にやめるとマイクが閉じ、返事を待つ間にやめると読み上げだけ止まって全文が残る。
     */
    @Test
    fun endVoice_stopsVoiceAndKeepsReply() = deskTest {
        desk.startVoice()
        test.runCurrent()
        desk.endVoice()
        test.runCurrent()
        assertFalse(f.ears.open)
        assertTrue(desk.endVoice() is Receipt.Rejected)

        val id = talk()
        desk.addSentence(id, "長い話。")
        pass(0.5)
        desk.endVoice()
        desk.addSentence(id, "続き。")
        desk.finishReply(id)
        pass(3.0)

        assertEquals(emptyList<String>(), f.mouth.spoken)
        assertEquals("長い話。続き。", f.rows.last().text)
        assertEquals(Activity.IDLE, f.state.activity)
        assertFalse(f.ears.open)
    }

    // endregion

    // region 返事が来ないとき

    /**
     * 番号：TEST-CONV-10
     * 確かめること：発言から 10 秒で最初の文が来ないと、予備の文で返すこと。
     * 成功の条件：10 秒で失敗（締め切り）として予備の文が残り、読み上げた後にまた聞き始める。
     */
    @Test
    fun firstSentence_late_fallsBack() = deskTest {
        talk()
        pass(9.9)
        assertEquals(Activity.THINKING, f.state.activity)
        pass(0.2)

        val line = FallbackLines.lineFor(FailureCause.DEADLINE)
        assertEquals(line, f.rows.last().text)
        assertEquals(FailureCause.DEADLINE, f.rows.last().failure)
        assertEquals(Activity.SPEAKING, f.state.activity)
        pass(1.1)
        assertEquals(listOf(line), f.mouth.spoken)
        assertEquals(Activity.LISTENING, f.state.activity)
    }

    /**
     * 番号：TEST-CONV-11
     * 確かめること：文の間が 10 秒空くと、そこで切り、届いた分に印を付けて残すこと。
     * 成功の条件：状態が「途中」になり、届いた文の後に印が付く。
     */
    @Test
    fun sentenceGap_late_cutsReply() = deskTest {
        desk.send("話して")
        pass(9.0)
        desk.addSentence(f.replyId, "昔々。")
        pass(9.0)
        assertEquals(Activity.THINKING, f.state.activity)
        pass(1.1)

        assertEquals("昔々。" + FallbackLines.CUT_MARK, f.rows.last().text)
        assertEquals(MessageStatus.CUT, f.rows.last().status)
        assertEquals(Activity.IDLE, f.state.activity)
    }

    /**
     * 番号：TEST-CONV-12
     * 確かめること：締め切りの後に届いた返事の文は断られること。
     * 成功の条件：受付票が「断った」になり、議事録も読み上げも変わらない。
     */
    @Test
    fun lateSentence_isRejected() = deskTest {
        desk.send("聞いて")
        val id = f.replyId
        pass(10.1)
        val before = f.rows

        assertTrue(desk.addSentence(id, "遅れた。") is Receipt.Rejected)
        assertTrue(desk.finishReply(id) is Receipt.Rejected)
        assertEquals(before, f.rows)
        assertEquals(emptyList<String>(), f.mouth.started)
    }

    /**
     * 番号：TEST-CONV-13
     * 確かめること：ネットがないときは AI を待たず、すぐ予備の文で返すこと。
     * 成功の条件：返事待ちにならず、ネットがないときの文が残る。
     */
    @Test
    fun offline_fallsBackAtOnce() = deskTest {
        f.network.isOnline.value = false
        desk.send("聞こえる？")

        assertNull(f.state.waiting)
        assertEquals(FailureCause.NO_NETWORK, f.rows.last().failure)
        assertEquals(FallbackLines.lineFor(FailureCause.NO_NETWORK), f.rows.last().text)
        assertFalse(f.state.aiTrouble)
    }

    /**
     * 番号：TEST-CONV-14
     * 確かめること：API キー、残高、月の上限の失敗で、それぞれの予備の文と案内が 1 回目から出ること。
     * 成功の条件：原因ごとに、議事録の文と状態の案内が対応する。
     */
    @Test
    fun accountFailures_showNoticeAtOnce() = deskTest {
        val expected = mapOf(
            FailureCause.API_KEY_REJECTED to Notice.API_KEY_REJECTED,
            FailureCause.NO_CREDIT to Notice.NO_CREDIT,
            FailureCause.SPEND_LIMIT to Notice.SPEND_LIMIT
        )
        for ((cause, notice) in expected) {
            desk.send("聞いて")
            assertNull(f.state.notice)
            desk.failReply(f.replyId, cause)
            assertEquals(notice, f.state.notice)
            assertEquals(FallbackLines.lineFor(cause), f.rows.last().text)
        }
        desk.dismissNotice()
        assertNull(f.state.notice)
    }

    /**
     * 番号：TEST-CONV-15
     * 確かめること：締め切りや混雑の失敗が 2 回続くと「AI につながらない」が出て、次の成功で消えること。
     * 成功の条件：1 回目では出ず、2 回目で出て、返事が届き終えると消える。
     */
    @Test
    fun repeatedFailures_showTroubleUntilSuccess() = deskTest {
        desk.send("一")
        desk.failReply(f.replyId, FailureCause.UNAVAILABLE)
        assertFalse(f.state.aiTrouble)
        desk.send("二")
        pass(10.1)
        assertTrue(f.state.aiTrouble)

        desk.send("三")
        desk.addSentence(f.replyId, "うん。")
        assertTrue(f.state.aiTrouble)
        desk.finishReply(f.replyId)
        assertFalse(f.state.aiTrouble)
    }

    /**
     * 番号：TEST-CONV-25
     * 確かめること：返事全体の締め切り（60 秒）を窓口係が見つけ、返事を閉じること。
     * 成功の条件：文が届き続けても 60 秒で切れ、届いた分が残る。
     */
    @Test
    fun reply_overSixtySeconds_isCut() = deskTest {
        desk.send("長く話して")
        val id = f.replyId
        repeat(9) {
            pass(6.5)
            desk.addSentence(id, "あ。")
        }
        assertEquals(id, f.state.waiting?.id)
        pass(1.6)

        assertNull(f.state.waiting)
        assertEquals("あ。".repeat(9) + FallbackLines.CUT_MARK, f.rows.last().text)
    }

    /**
     * 番号：TEST-CONV-29
     * 確かめること：起動時に考え中のまま残った往復は、失敗として閉じられること。
     * 成功の条件：残っていた返事待ちの行が、「アプリが止まった」の失敗と予備の文になる。
     */
    @Test
    fun recover_closesPendingReplies() = runTest {
        val before = DeskFixture(backgroundScope)
        before.saveKey()
        before.desk.send("聞いて")
        val after = DeskFixture(backgroundScope)
        after.conversations.messages.value = before.rows

        after.desk.recover()

        assertEquals(MessageStatus.FAILED, after.rows.last().status)
        assertEquals(FailureCause.INTERRUPTED, after.rows.last().failure)
        assertEquals(FallbackLines.lineFor(FailureCause.INTERRUPTED), after.rows.last().text)
    }

    // endregion

    // region 始められないとき

    /**
     * 番号：TEST-CONV-22
     * 確かめること：API キーがない、または読めないと、会話を始めずに案内を出すこと。
     * 成功の条件：声も文字も断られ、議事録に何も残らず、マイクも開かない。
     */
    @Test
    fun noApiKey_rejectsConversation() = deskTest {
        f.settings.failReadApiKey = true

        assertTrue(desk.startVoice() is Receipt.Rejected)
        assertEquals(Notice.NO_API_KEY, f.state.notice)
        assertTrue(desk.send("聞いて") is Receipt.Rejected)
        assertEquals(0, f.rows.size)
        assertEquals(0, f.ears.opened)
    }

    /**
     * 番号：TEST-CONV-26
     * 確かめること：モードが分からないときは、声の会話を始めてもマイクが開かないこと。
     * 成功の条件：声は断られてマイクが 1 度も開かず、文字は送れる。
     */
    @Test
    fun unknownMode_keepsMicrophoneClosed() = deskTest {
        f.mode.set(AstrMode.UNKNOWN)

        assertTrue(desk.startVoice() is Receipt.Rejected)
        assertEquals(Notice.QUIET, f.state.notice)
        assertEquals(0, f.ears.opened)
        assertEquals(Receipt.Done(Unit), desk.send("文字なら？"))
    }

    /**
     * 番号：TEST-CONV-27
     * 確かめること：マイクの権限がないと、聞かずに理由を返し、案内を出すこと。
     * 成功の条件：始めるときは断られ、会話の途中で外されたら次に聞く前に声の会話が終わる。
     */
    @Test
    fun noPermission_isNotOpened() = deskTest {
        f.micGranted = false
        assertTrue(desk.startVoice() is Receipt.Rejected)
        assertEquals(Notice.MIC_PERMISSION, f.state.notice)

        f.micGranted = true
        val id = talk()
        f.micGranted = false
        desk.addSentence(id, "うん。")
        desk.finishReply(id)
        pass(1.1)

        assertFalse(f.state.inVoice)
        assertEquals(Notice.MIC_PERMISSION, f.state.notice)
        assertEquals(1, f.ears.opened)
    }

    /**
     * 番号：TEST-CONV-28
     * 確かめること：聞いている途中でマイクが使えなくなると、声の会話を止めて理由を出すこと。
     * 成功の条件：マイクが閉じ、声の会話が終わり、「マイクが使えない」の案内が出る。
     */
    @Test
    fun microphoneTaken_endsVoice() = deskTest {
        desk.startVoice()
        test.runCurrent()
        hear(Heard.Failed(HearingProblem.UNAVAILABLE))

        assertFalse(f.state.inVoice)
        assertFalse(f.ears.open)
        assertEquals(Notice.MIC_UNAVAILABLE, f.state.notice)
    }

    /**
     * 番号：TEST-CONV-52
     * 確かめること：声の会話中に聞かないモードになると、マイクも読み上げもすぐ止まること。
     * 成功の条件：聞いている間ならマイクが閉じ、話している間なら声が止まり、返事は文字で残る。
     */
    @Test
    fun quietMode_stopsEarsAndMouth() = deskTest {
        desk.startVoice()
        test.runCurrent()
        f.mode.set(AstrMode.QUIET)
        test.runCurrent()
        assertFalse(f.ears.open)
        assertFalse(f.state.inVoice)
        assertEquals(Notice.QUIET, f.state.notice)

        f.mode.set(AstrMode.NORMAL)
        val id = talk()
        desk.addSentence(id, "今日はね。")
        pass(0.5)
        f.mode.set(AstrMode.QUIET)
        test.runCurrent()
        desk.addSentence(id, "晴れだよ。")
        desk.finishReply(id)
        pass(5.0)

        assertEquals(emptyList<String>(), f.mouth.spoken)
        assertEquals(1, f.mouth.started.size)
        assertEquals("今日はね。晴れだよ。", f.rows.last().text)
        assertFalse(f.ears.open)
    }

    /**
     * 番号：TEST-CONV-52
     * 確かめること：窓口係が保存を待っている間でも、聞かないモードで声がすぐ止まること。
     * 成功の条件：鍵が空く前に読み上げが止まり、その後の文も予備の文も読まれない。
     */
    @Test
    fun quietMode_whileStoring_stopsMouthAtOnce() = deskTest {
        val id = talk()
        f.mouth.duration = 5.seconds
        desk.addSentence(id, "長い文。")
        test.runCurrent()
        f.conversations.writeDelay = 4.seconds
        val finishing = test.async { desk.finishReply(id) }
        test.runCurrent()
        f.mode.set(AstrMode.QUIET)
        test.runCurrent()
        assertFalse(f.mouth.speaking)

        pass(10.0)
        finishing.await()
        assertEquals(1, f.mouth.started.size)
        assertEquals(emptyList<String>(), f.mouth.spoken)
        assertFalse(f.state.inVoice)
    }

    // endregion

    // region 部品の失敗

    /**
     * 番号：TEST-CONV-61
     * 確かめること：読み上げが失敗しても会話は続き、文字が残ること。
     * 成功の条件：「声が出せない」の案内が出て、返事の全文が残り、また聞き始める。
     */
    @Test
    fun speechFailure_keepsConversation() = deskTest {
        f.mouth.fail = true
        val id = talk()
        desk.addSentence(id, "一つ目。")
        desk.addSentence(id, "二つ目。")
        desk.finishReply(id)
        test.runCurrent()

        assertEquals(Notice.VOICE_OUTPUT_FAILED, f.state.notice)
        assertEquals("一つ目。二つ目。", f.rows.last().text)
        assertEquals(Activity.LISTENING, f.state.activity)
    }

    /**
     * 番号：TEST-CONV-61
     * 確かめること：読み上げが終わらないときも、締め切りで次へ進むこと。
     * 成功の条件：1 文の締め切りの後に、また聞き始める。
     */
    @Test
    fun speechStuck_movesOn() = deskTest {
        f.mouth.duration = 1.hours
        val id = talk()
        desk.addSentence(id, "五文字。")
        desk.finishReply(id)
        pass(11.7)

        assertEquals(Notice.VOICE_OUTPUT_FAILED, f.state.notice)
        assertEquals(Activity.LISTENING, f.state.activity)
    }

    /**
     * 番号：TEST-CONV-62
     * 確かめること：聞こえた後に音声認識が黙ったら、15 秒で声の会話を終えて案内を出すこと。
     * 成功の条件：最後に聞こえてから 15 秒でマイクが閉じ、「マイクが使えない」の案内が出る。
     */
    @Test
    fun recognizerStuck_endsVoice() = deskTest {
        desk.startVoice()
        test.runCurrent()
        hear(Heard.Partial("えっと"))
        pass(14.9)
        assertTrue(f.ears.open)
        pass(0.2)

        assertFalse(f.ears.open)
        assertFalse(f.state.inVoice)
        assertEquals(Notice.MIC_UNAVAILABLE, f.state.notice)
    }

    /**
     * 番号：TEST-CONV-64
     * 確かめること：議事録に保存できないと、返事を待たずに案内を出すこと。
     * 成功の条件：受付票が「失敗した」になり、「保存できない」の案内が出て、マイクも閉じる。
     */
    @Test
    fun storageFailure_stopsWaiting() = deskTest {
        desk.startVoice()
        test.runCurrent()
        f.conversations.failWrites = true

        assertTrue(desk.send("残して") is Receipt.Failed)
        test.runCurrent()
        assertNull(f.state.waiting)
        assertEquals(Notice.STORAGE_FAILED, f.state.notice)
        assertFalse(f.ears.open)
    }

    /**
     * 番号：TEST-CONV-62
     * 確かめること：話している途中で入力欄を空にしても、15 秒の打ち切りが残ること。
     * 成功の条件：最後に聞こえてから 15 秒で声の会話が終わる。
     */
    @Test
    fun draftClearedWhileHearing_keepsStuckLimit() = deskTest {
        desk.startVoice()
        desk.setDraftPresent(true)
        pass(11.0)
        hear(Heard.Partial("えっと"))
        desk.setDraftPresent(false)
        pass(15.1)

        assertFalse(f.ears.open)
        assertEquals(Notice.MIC_UNAVAILABLE, f.state.notice)
    }

    /**
     * 番号：TEST-CONV-64
     * 確かめること：返事を議事録に残せなくても、届いた文字が見えたままになること。
     * 成功の条件：残せなかった返事が状態に出て、次の発言で消える。
     */
    @Test
    fun replyNotStored_staysInState() = deskTest {
        desk.send("聞いて")
        desk.addSentence(f.replyId, "答えだよ。")
        f.conversations.failWrites = true
        desk.finishReply(f.replyId)
        assertEquals("答えだよ。", f.state.unsavedReply)
        assertEquals(Notice.STORAGE_FAILED, f.state.notice)

        f.conversations.failWrites = false
        desk.send("次")
        assertNull(f.state.unsavedReply)
        assertNull(f.state.notice)
    }

    /**
     * 番号：TEST-CONV-64
     * 確かめること：会話を開く、片付ける、要約を残すときに保存できなければ、「失敗した」が返ること。
     * 成功の条件：3 つとも Failed になり、要約の失敗では声の会話が続く。
     */
    @Test
    fun openRecoverSummary_storageFailure_fails() = deskTest {
        desk.startVoice()
        test.runCurrent()
        f.conversations.failWrites = true

        assertTrue(desk.saveSummary(1, "要約", 1) is Receipt.Failed)
        assertTrue(f.ears.open)
        assertTrue(desk.recover() is Receipt.Failed)
        assertTrue(desk.open() is Receipt.Failed)
        assertEquals(Notice.STORAGE_FAILED, f.state.notice)
    }

    /**
     * 番号：TEST-CONV-66
     * 確かめること：前の仕事が終わらないとき、10 秒待って断ること。
     * 成功の条件：保存を待つ仕事が続く間は「断った」になり、終わればまた受け付ける。
     */
    @Test
    fun busyDesk_rejectsAfterTenSeconds() = deskTest {
        f.conversations.writeDelay = 4.seconds
        val sending = test.async { desk.send("遅い") }
        test.runCurrent()
        val ending = test.async { desk.endVoice() }
        pass(10.1)
        assertEquals(Receipt.Rejected("実行中"), ending.await())

        assertEquals(Receipt.Done(Unit), sending.await())
        f.conversations.writeDelay = 0.seconds
        assertEquals(Receipt.Rejected("声の会話中でない"), desk.endVoice())
    }

    // endregion
}
