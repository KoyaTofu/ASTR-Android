package io.github.koyatofu.astr.data.conversation

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.data.db.AstrDatabase
import io.github.koyatofu.astr.data.db.inMemoryDatabase
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineFirstConversationRepositoryTest {
    private val clock = FakeClock()
    private lateinit var database: AstrDatabase
    private lateinit var repository: OfflineFirstConversationRepository

    private val today = LocalDate.of(2026, 12, 20)

    @Before
    fun setUp() {
        database = inMemoryDatabase()
        repository = OfflineFirstConversationRepository(database.conversationDao(), clock)
    }

    @After
    fun tearDown() {
        database.close()
    }

    private suspend fun say(
        sessionId: Long,
        text: String,
        status: MessageStatus = MessageStatus.OK
    ): Long {
        clock.advance(1.seconds)
        return repository.addMessage(
            NewMessage(sessionId, clock.now(), Speaker.USER, InputKind.TEXT, text, status)
        ).getOrThrow()
    }

    // region 会話セッション

    /**
     * 番号：TEST-CONV-33
     * 確かめること：同じ日は今の会話セッションを使い続け、日が変わると閉じて新しく始めること。
     * 成功の条件：同じ日に 2 回求めると同じ ID が返る。次の日は違う ID が返り、前の会話セッションに終了日時が入る。
     */
    @Test
    fun currentSession_sameDayReuses_nextDayEndsAndStartsNew() = runTest {
        val first = repository.currentSession(today).getOrThrow()
        val again = repository.currentSession(today).getOrThrow()
        clock.advance(1.seconds)
        val tomorrow = repository.currentSession(today.plusDays(1)).getOrThrow()

        assertEquals(first.id, again.id)
        assertNotEquals(first.id, tomorrow.id)
        assertEquals(today.plusDays(1), tomorrow.day)
        assertNull(tomorrow.endedAt)
        assertEquals(clock.now(), repository.observeSession(first.id).first()!!.endedAt)
    }

    // endregion

    // region 議事録

    /**
     * 番号：TEST-CONV-34
     * 確かめること：議事録が、会話セッションごとに時刻の順で読めること。
     * 成功の条件：足した順と違う時刻の行も時刻の順に並び、別の会話セッションの行は入らない。
     */
    @Test
    fun observeMessages_returnsOnlyThisConversationInTimeOrder() = runTest {
        val session = repository.currentSession(today).getOrThrow()
        val other = repository.currentSession(today.plusDays(1)).getOrThrow()
        val later = clock.now() + 10.seconds
        repository.addMessage(
            NewMessage(session.id, later, Speaker.USER, InputKind.VOICE, "後", MessageStatus.OK)
        ).getOrThrow()
        say(session.id, "先")
        say(other.id, "別の会話セッション")

        val texts = repository.observeMessages(session.id).first().map { it.text }

        assertEquals(listOf("先", "後"), texts)
    }

    /**
     * 番号：TEST-CONV-35
     * 確かめること：返事待ちの行は、返事の中身で閉じられること。
     * 成功の条件：中身、状態、T-1 の寝る意思が書き換わる。
     */
    @Test
    fun finishReply_pendingRow_isUpdated() = runTest {
        val session = repository.currentSession(today).getOrThrow()
        val reply = say(session.id, "", MessageStatus.PENDING)

        val result = repository.finishReply(
            reply,
            FinishedReply("おやすみ。", MessageStatus.OK, farewell = Farewell.SLEEP)
        )

        assertTrue(result.isSuccess)
        val row = repository.observeMessages(session.id).first().single()
        assertEquals("おやすみ。", row.text)
        assertEquals(MessageStatus.OK, row.status)
        assertEquals(Farewell.SLEEP, row.farewell)
    }

    /**
     * 番号：TEST-CONV-35
     * 確かめること：返事待ちでない行は、返事として書き換えられないこと。
     * 成功の条件：失敗が返り、行の中身は元のまま。
     */
    @Test
    fun finishReply_closedRow_failsWithoutChange() = runTest {
        val session = repository.currentSession(today).getOrThrow()
        val message = say(session.id, "元の発言")

        val result = repository.finishReply(message, FinishedReply("上書き", MessageStatus.OK))

        assertTrue(result.isFailure)
        assertEquals("元の発言", repository.observeMessages(session.id).first().single().text)
    }

    /**
     * 番号：TEST-CONV-35
     * 確かめること：返事待ちの行を、予備の文と原因を付けて失敗で閉じられること。
     * 成功の条件：状態が失敗になり、原因と予備の文が入る。
     */
    @Test
    fun finishReply_failedWithCause_isUpdated() = runTest {
        val session = repository.currentSession(today).getOrThrow()
        val reply = say(session.id, "", MessageStatus.PENDING)

        repository.finishReply(
            reply,
            FinishedReply("予備の文", MessageStatus.FAILED, failure = FailureCause.NO_NETWORK)
        ).getOrThrow()

        val row = repository.observeMessages(session.id).first().single()
        assertEquals(MessageStatus.FAILED, row.status)
        assertEquals(FailureCause.NO_NETWORK, row.failure)
        assertEquals("予備の文", row.text)
    }

    /**
     * 番号：TEST-CONV-35
     * 確かめること：失敗なのに原因がない、または成功なのに原因がある閉じ方は断ること。
     * 成功の条件：どちらも失敗が返り、行は返事待ちのまま。
     */
    @Test
    fun finishReply_causeMismatch_failsWithoutChange() = runTest {
        val session = repository.currentSession(today).getOrThrow()
        val reply = say(session.id, "", MessageStatus.PENDING)

        val noCause = repository.finishReply(reply, FinishedReply("", MessageStatus.FAILED))
        val okWithCause = repository.finishReply(
            reply,
            FinishedReply("返事", MessageStatus.OK, failure = FailureCause.DEADLINE)
        )

        assertTrue(noCause.isFailure)
        assertTrue(okWithCause.isFailure)
        val row = repository.observeMessages(session.id).first().single()
        assertEquals(MessageStatus.PENDING, row.status)
    }

    /**
     * 番号：TEST-CONV-35
     * 確かめること：残っている返事待ちの行を、まとめて失敗で閉じられること。
     * 成功の条件：返事待ちの行だけが失敗と原因と予備の文に変わり、閉じた数が返る。
     */
    @Test
    fun failPendingReplies_closesOnlyPendingRows() = runTest {
        val session = repository.currentSession(today).getOrThrow()
        say(session.id, "発言")
        say(session.id, "", MessageStatus.PENDING)

        val closed = repository.failPendingReplies(FailureCause.INTERRUPTED, "予備の文").getOrThrow()

        assertEquals(1, closed)
        val rows = repository.observeMessages(session.id).first()
        assertEquals(listOf(MessageStatus.OK, MessageStatus.FAILED), rows.map { it.status })
        assertEquals(listOf(null, FailureCause.INTERRUPTED), rows.map { it.failure })
        assertEquals(listOf("発言", "予備の文"), rows.map { it.text })
    }

    // endregion

    // region 要約

    /**
     * 番号：TEST-CONV-30
     * 確かめること：要約と、要約に入れた範囲が、一緒に保存されること。
     * 成功の条件：保存の後、要約と範囲の両方が入っている。
     */
    @Test
    fun saveSummary_savesSummaryAndRangeTogether() = runTest {
        val session = repository.currentSession(today).getOrThrow()
        val until = say(session.id, "古い発言")

        repository.saveSummary(session.id, "要約", until).getOrThrow()

        val saved = repository.observeSession(session.id).first()!!
        assertEquals("要約", saved.summary)
        assertEquals(until, saved.summarizedUntil)
    }

    /**
     * 番号：TEST-CONV-30
     * 確かめること：範囲が別の会話セッションの議事録を指すときは、要約も範囲も保存されないこと。
     * 成功の条件：失敗が返り、要約と範囲の両方が空のまま。
     */
    @Test
    fun saveSummary_rangeOfOtherConversation_savesNothing() = runTest {
        val session = repository.currentSession(today).getOrThrow()
        val other = repository.currentSession(today.plusDays(1)).getOrThrow()
        val otherMessage = say(other.id, "別の会話セッションの発言")

        val result = repository.saveSummary(session.id, "要約", otherMessage)

        assertTrue(result.isFailure)
        val saved = repository.observeSession(session.id).first()!!
        assertNull(saved.summary)
        assertNull(saved.summarizedUntil)
    }

    // endregion
}
