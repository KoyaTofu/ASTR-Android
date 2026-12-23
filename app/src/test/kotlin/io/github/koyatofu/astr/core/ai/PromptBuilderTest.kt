package io.github.koyatofu.astr.core.ai

import io.github.koyatofu.astr.core.ai.LlmMessage.Role.ASSISTANT
import io.github.koyatofu.astr.core.ai.LlmMessage.Role.USER
import io.github.koyatofu.astr.data.conversation.ChatSession
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.conversation.InputKind
import io.github.koyatofu.astr.data.conversation.Message
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.settings.AstrSettings
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {
    private companion object {
        const val INSTRUCTION_START = "あなたは ASTR の双子です。"

        /** 発言の頭に付く時刻（[start] の日本時間）。 */
        const val AT = "[2027-01-15(金) 17:00] "
    }

    private val builder = PromptBuilder { ZoneId.of("Asia/Tokyo") }
    private val settings = AstrSettings()
    private val start = Instant.fromEpochSeconds(1_800_000_000)

    private fun session(summary: String? = null, until: Long? = null) =
        ChatSession(1, LocalDate.of(2026, 12, 20), start, null, summary, until)

    private fun message(
        id: Long,
        speaker: Speaker,
        text: String,
        status: MessageStatus = MessageStatus.OK,
        failure: FailureCause? =
            if (status == MessageStatus.FAILED) FailureCause.DEADLINE else null
    ) = Message(
        id = id,
        sessionId = 1,
        createdAt = start,
        speaker = speaker,
        input = InputKind.VOICE,
        text = text,
        status = status,
        failure = failure,
        hasAttachments = false
    )

    /** [count] 往復の議事録。ID は 1 から順に振る。 */
    private fun turns(count: Int) = (1..count).flatMap {
        listOf(
            message(it * 2L - 1, Speaker.USER, "発言$it"),
            message(it * 2L, Speaker.AI, "返事$it")
        )
    }

    // region 送る中身の並び

    /**
     * 番号：TEST-CONV-17
     * 確かめること：送るものが、指示、双子の設定、要約、直近の往復、今の発言の順に並び、前の 3 つに印が付くこと。
     * 成功の条件：最初が双子への指示で、指示と設定と要約に印があり、声の会話中かどうかの塊には印がない。会話は要約の後の行が話者と発言の時刻つきで順に並び、最後の今の発言だけに印が付く。
     */
    @Test
    fun conversationRequest_ordersInstructionSummaryHistoryAndCurrent() {
        val history = turns(3) + message(7, Speaker.USER, "今の発言")

        val request = builder.conversationRequest(
            settings,
            session(summary = "前の話", until = 2),
            history,
            inVoice = true
        )

        assertEquals(listOf(true, true, true, false), request.system.map { it.cached })
        assertEquals("ここまでの会話の要約：\n前の話", request.system[2].text)
        assertEquals("今は声の会話中です。", request.system[3].text)
        assertEquals(
            listOf("${AT}発言2", "返事2", "${AT}発言3", "返事3", "${AT}今の発言"),
            request.messages.map { it.text }
        )
        assertEquals(INSTRUCTION_START, request.system[0].text.take(INSTRUCTION_START.length))
        assertEquals(
            listOf(USER, ASSISTANT, USER, ASSISTANT, USER),
            request.messages.map { it.role }
        )
        assertEquals(listOf(false, false, false, false, true), request.messages.map { it.cached })
        assertEquals(listOf("end_conversation"), request.tools.map { it.name })
    }

    /**
     * 番号：TEST-CONV-17
     * 確かめること：要約がないときは要約の塊を入れず、返事待ちと失敗した返事は送らないこと。
     * 成功の条件：指示、双子の設定、声の会話中かどうかの 3 つだけになり、会話には発言と成功した返事だけが入る。
     */
    @Test
    fun conversationRequest_withoutSummary_skipsSummaryAndUnsentRows() {
        val history = listOf(
            message(1, Speaker.USER, "発言1"),
            message(2, Speaker.AI, "予備の文", MessageStatus.FAILED),
            message(3, Speaker.USER, "発言2"),
            message(4, Speaker.AI, "", MessageStatus.PENDING)
        )

        val request = builder.conversationRequest(settings, session(), history, inVoice = false)

        assertEquals(listOf(true, true, false), request.system.map { it.cached })
        assertEquals(listOf("${AT}発言1", "${AT}発言2"), request.messages.map { it.text })
    }

    /**
     * 番号：TEST-CONV-73
     * 確かめること：言い直しでやめた返事の発言を、答え終わるまで、まだ答えていない発言として伝えること。
     * 成功の条件：続けて言い直した 2 つが古い順に並ぶ。答え終えた話、失敗した話、今の発言は入らない。
     */
    @Test
    fun heldUtterances_areSentUntilAnswered() {
        val superseded = FailureCause.SUPERSEDED
        val history = listOf(
            message(1, Speaker.USER, "済んだ話"),
            message(2, Speaker.AI, "うん", MessageStatus.OK),
            message(3, Speaker.USER, "天気は？"),
            message(4, Speaker.AI, "次で", MessageStatus.FAILED, superseded),
            message(5, Speaker.USER, "予定は？"),
            message(6, Speaker.AI, "明日は", MessageStatus.CUT, superseded),
            message(7, Speaker.USER, "失敗した話"),
            message(8, Speaker.AI, "ごめん", MessageStatus.FAILED),
            message(9, Speaker.USER, "もう一回")
        )
        fun last(rows: List<Message>) =
            builder.conversationRequest(settings, session(), rows, inVoice = false).system.last()
        val held = last(history).text.lines().filter { it.startsWith("・") }
        assertEquals(listOf("・${AT}天気は？", "・${AT}予定は？"), held)
        assertTrue("前の話の答えは" in last(history).text)

        val answered = history + message(10, Speaker.AI, "全部の答え") +
            message(11, Speaker.USER, "ありがとう")
        assertFalse("まだ答えていない" in last(answered).text)
        assertFalse("まだ答えていない" in last(emptyList()).text)

        // 答えた返事を忘れて、行がなくなっていても、答え直さない
        val forgotten = builder.conversationRequest(
            settings,
            session(),
            history,
            inVoice = false,
            answeredUntil = 6
        )
        assertFalse("まだ答えていない" in forgotten.system.last().text)
    }

    /**
     * 番号：TEST-CONV-38
     * 確かめること：返事の長さの上限が、声の会話中かどうかで設定の値になること。
     * 成功の条件：声の会話中は 1,024、テキストは 4,096 になる。
     */
    @Test
    fun conversationRequest_maxTokensFollowsVoiceMode() {
        val history = turns(1)

        val voice = builder.conversationRequest(settings, session(), history, inVoice = true)
        val text = builder.conversationRequest(settings, session(), history, inVoice = false)

        assertEquals(1_024, voice.maxTokens)
        assertEquals(4_096, text.maxTokens)
    }

    // endregion

    // region 要約に回す往復

    /**
     * 番号：TEST-CONV-20
     * 確かめること：要約していない往復が、直近履歴往復数と要約単位往復数の和に達するまで、要約に回さないこと。
     * 成功の条件：初期値（20 と 10）で 29 往復なら、要約に回す往復はない。
     */
    @Test
    fun foldPlan_belowThreshold_returnsNull() {
        assertNull(builder.foldPlan(settings, session(), turns(29)))
    }

    /**
     * 番号：TEST-CONV-20
     * 確かめること：和に達したら、古い方から要約単位往復数だけを要約に回すこと。
     * 成功の条件：初期値で 30 往復なら、最初の 10 往復（20 行）を回し、要約済み議事録 ID は 20 になる。
     */
    @Test
    fun foldPlan_atThreshold_foldsOldestBatch() {
        val plan = builder.foldPlan(settings, session(), turns(30))!!

        assertEquals(20, plan.messages.size)
        assertEquals(20L, plan.summarizedMessageId)
    }

    /**
     * 番号：TEST-CONV-20
     * 確かめること：往復数の設定を変えると、その値で要約に回す量が決まり、要約済みの行は数えないこと。
     * 成功の条件：3 と 2 にすると、要約済みの 1 往復を除いた 5 往復で、その最初の 2 往復を回す。
     */
    @Test
    fun foldPlan_followsSettingsAndSkipsSummarizedRows() {
        val small = settings.copy(recentHistoryTurns = 3, summaryBatchTurns = 2)

        val plan = builder.foldPlan(small, session(summary = "前", until = 2), turns(6))!!

        assertEquals(listOf(3L, 4L, 5L, 6L), plan.messages.map { it.id })
        assertEquals(6L, plan.summarizedMessageId)
        assertNull(builder.foldPlan(small, session(summary = "前", until = 2), turns(5)))
    }

    /**
     * 番号：TEST-CONV-20
     * 確かめること：返事待ちの今の発言は往復に数えず、失敗した返事は要約に入れないこと。
     * 成功の条件：3 と 2 で、返事のある 4 往復と返事待ちの発言では回さない。5 往復目が失敗の返事なら、その予備の文は要約に入らない。
     */
    @Test
    fun foldPlan_ignoresPendingTurnAndFailedReplies() {
        val small = settings.copy(recentHistoryTurns = 3, summaryBatchTurns = 2)
        val waiting = turns(4) + message(9, Speaker.USER, "今の発言") +
            message(10, Speaker.AI, "", MessageStatus.PENDING)
        val failedFirst = listOf(
            message(1, Speaker.USER, "発言1"),
            message(2, Speaker.AI, "予備の文", MessageStatus.FAILED)
        ) + turns(5).drop(2)

        assertNull(builder.foldPlan(small, session(), waiting))
        val plan = builder.foldPlan(small, session(), failedFirst)!!
        assertEquals(listOf(1L, 3L, 4L), plan.messages.map { it.id })
        assertEquals(4L, plan.summarizedMessageId)
    }

    /**
     * 番号：TEST-CONV-20
     * 確かめること：要約に回した後は、送る会話が直近履歴往復数と今の発言になること。
     * 成功の条件：3 と 2 で 5 往復を要約に回した後、今の発言を足して組み立てると、3 往復と今の発言の 7 件になる。
     */
    @Test
    fun afterFold_requestSendsRecentTurnsAndCurrent() {
        val small = settings.copy(recentHistoryTurns = 3, summaryBatchTurns = 2)
        val history = turns(5)
        val plan = builder.foldPlan(small, session(), history)!!
        val folded = session(summary = "要約", until = plan.summarizedMessageId)

        val request = builder.conversationRequest(
            small,
            folded,
            history + message(11, Speaker.USER, "今の発言"),
            inVoice = true
        )

        assertEquals(7, request.messages.size)
        assertEquals("${AT}発言3", request.messages.first().text)
    }

    // endregion
}
