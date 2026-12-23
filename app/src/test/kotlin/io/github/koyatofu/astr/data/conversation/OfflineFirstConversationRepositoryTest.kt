package io.github.koyatofu.astr.data.conversation

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.data.crypto.FakeTextCipher
import io.github.koyatofu.astr.data.db.AstrDatabase
import io.github.koyatofu.astr.data.db.inMemoryDatabase
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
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
    private val cipher = FakeTextCipher()
    private lateinit var database: AstrDatabase
    private lateinit var repository: OfflineFirstConversationRepository

    private val today = LocalDate.of(2026, 12, 20)

    @Before
    fun setUp() {
        database = inMemoryDatabase()
        repository = OfflineFirstConversationRepository(database.conversationDao(), clock, cipher)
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

    // region 前のやりとり

    /**
     * 番号：TEST-CONV-71
     * 確かめること：今日より前のやりとりを、日をまたいで新しいほうから決めた往復だけ読めること。
     * 成功の条件：往復は発言の数で数え、返事も付いてくる。今日の会話は混ざらず、足りなければあるだけ出る。
     */
    @Test
    fun observeEarlierMessages_countsTurnsAcrossDays() = runTest {
        suspend fun talk(daysAgo: Long, vararg texts: String): Long {
            val id = repository.currentSession(today.minusDays(daysAgo)).getOrThrow().id
            texts.forEach { text ->
                say(id, text)
                val reply = NewMessage(
                    id,
                    clock.now(),
                    Speaker.AI,
                    InputKind.TEXT,
                    "$text の返事",
                    MessageStatus.OK
                )
                repository.addMessage(reply).getOrThrow()
            }
            return id
        }
        talk(5, "一", "二")
        talk(1, "三", "四")
        val now = talk(0, "今日")

        suspend fun read(turns: Int) = repository.observeEarlierMessages(now, turns).first()
        assertEquals(
            listOf("二", "二 の返事", "三", "三 の返事", "四", "四 の返事"),
            read(3).map { it.message.text }
        )
        assertEquals(
            listOf(5L, 5L, 1L, 1L, 1L, 1L).map(today::minusDays),
            read(3).map { it.sessionDate }
        )
        assertEquals(8, read(4).size)
        assertEquals(8, read(10).size)
    }

    // endregion

    // region 暗号と、消すこと

    /**
     * 番号：TEST-MEM-07
     * 確かめること：議事録が、発言と要約ごと消えること。今日の会話、返事待ちのある会話、もうない会話は消えないこと。
     * 成功の条件：昨日の会話だけが行ごとなくなり、ほかは結果の種類で断られて残る。
     */
    @Test
    fun deleteSession_removesOnlyFinishedDays() = runTest {
        val old = repository.currentSession(today.minusDays(2)).getOrThrow().id
        say(old, "おととい")
        val yesterday = repository.currentSession(today.minusDays(1)).getOrThrow().id
        say(yesterday, "昨日")
        val waiting = say(yesterday, "", MessageStatus.PENDING)

        assertEquals(listOf(yesterday, old), repository.observeSessions().first().map { it.id })
        suspend fun delete(id: Long) = repository.deleteSession(id, today).getOrThrow()
        assertEquals(DeletedSession.WAITING, delete(yesterday))
        assertEquals(DeletedSession.DELETED, delete(old))
        assertEquals(DeletedSession.NOT_FOUND, delete(old))
        assertTrue(repository.observeMessages(old).first().isEmpty())
        assertEquals(2, repository.observeMessages(yesterday).first().size)

        repository.finishReply(waiting, FinishedReply("返事", MessageStatus.OK)).getOrThrow()
        val now = repository.currentSession(today).getOrThrow().id
        assertEquals(DeletedSession.TODAY, delete(now))
        assertEquals(DeletedSession.DELETED, delete(yesterday))
    }

    /**
     * 番号：TEST-MEM-07
     * 確かめること：消す途中で失敗したら、何も消えないこと。
     * 成功の条件：会話セッションの行を消せないとき、先に消した発言も戻る。
     */
    @Test
    fun deleteSession_failsMidway_keepsAll() = runTest {
        val id = repository.currentSession(today.minusDays(1)).getOrThrow().id
        say(id, "昨日")
        database.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER stop BEFORE DELETE ON chat_sessions " +
                "BEGIN SELECT RAISE(ABORT, '消せない'); END"
        )
        assertTrue(repository.deleteSession(id, today).isFailure)
        assertEquals("昨日", repository.observeMessages(id).first().single().text)
    }

    /**
     * 番号：TEST-MEM-08
     * 確かめること：本文と要約が暗号で保存され、読むと元に戻ること。前の版の行も読め、暗号に書き直されること。
     * 成功の条件：データベースの中の文字に元の文がなく、置き場から読むと元の文になる。
     */
    @Test
    fun texts_areEncrypted_andOldRowsAreRewritten() = runTest {
        val dao = database.conversationDao()
        val id = repository.currentSession(today).getOrThrow().id
        val first = say(id, "猫を飼ってる")
        repository.saveSummary(id, "猫の話", first).getOrThrow()
        assertEquals("v1:00000000:るてっ飼を猫", dao.observeMessages(id).first().single().text)
        assertEquals("v1:00000000:話の猫", dao.findSession(id)?.summary)
        assertEquals("猫の話", repository.observeSession(id).first()?.summary)

        val old = dao.observeMessages(id).first().single().copy(id = 0, text = "V1:前の版")
        dao.insertMessage(old)
        dao.updateSummary(id, "前の要約", first)
        assertEquals("V1:前の版", repository.observeMessages(id).first().last().text)
        repository.encryptOldTexts().getOrThrow()
        assertEquals("v1:00000000:版の前:1V", dao.observeMessages(id).first().last().text)
        assertEquals("v1:00000000:約要の前", dao.findSession(id)?.summary)
        assertEquals("V1:前の版", repository.observeMessages(id).first().last().text)

        // 読んだ後に変わった行は、上書きしない
        dao.replaceSummary(id, "古い要約", "v1:00000000:約要い古")
        dao.replaceMessage(first, "古い文", "v1:00000000:文い古")
        assertEquals("猫を飼ってる", repository.observeMessages(id).first().first().text)
        assertEquals("前の要約", repository.observeSession(id).first()?.summary)
    }

    /**
     * 番号：TEST-MEM-09
     * 確かめること：鍵を失った発言と要約があっても、会話を読めること。
     * 成功の条件：発言は「読めなくなった」と出て、要約はまだないものとして扱われる。
     */
    @Test
    fun lostTexts_doNotStopReading() = runTest {
        val id = repository.currentSession(today).getOrThrow().id
        val first = say(id, "一")
        say(id, "二")
        repository.saveSummary(id, "要約", first).getOrThrow()
        cipher.lost = setOf("一", "要約")
        assertEquals(
            listOf("（読めなくなった発言）", "二"),
            repository.observeMessages(id).first().map { it.text }
        )
        val session = checkNotNull(repository.observeSession(id).first())
        assertNull(session.summary)
        assertNull(session.summarizedMessageId)
    }

    // endregion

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
        assertEquals(today.plusDays(1), tomorrow.sessionDate)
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
            FinishedReply("おやすみ。", MessageStatus.OK)
        )

        assertTrue(result.isSuccess)
        val row = repository.observeMessages(session.id).first().single()
        assertEquals("おやすみ。", row.text)
        assertEquals(MessageStatus.OK, row.status)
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
        assertEquals(until, saved.summarizedMessageId)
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
        assertNull(saved.summarizedMessageId)
    }

    // endregion

    // region 忘れる

    private suspend fun reply(sessionId: Long, text: String): Long {
        clock.advance(1.seconds)
        return repository.addMessage(
            NewMessage(
                sessionId,
                clock.now(),
                Speaker.AI,
                InputKind.TEXT,
                text,
                MessageStatus.OK
            )
        ).getOrThrow()
    }

    /**
     * 番号：TEST-MEM-20
     * 確かめること：忘れた行が、議事録にも探した結果にも出ず、データベースには残ること。
     * 成功の条件：選んだ行、頼んだ発言とその返事が消えて見える。全部忘れた会話は、一覧に出ない。
     */
    @Test
    fun forgetMessages_hidesRowsButKeepsData() = runTest {
        val old = repository.currentSession(today.minusDays(1)).getOrThrow().id
        val first = say(old, "猫の名前はタマ")
        val id = repository.currentSession(today).getOrThrow().id
        say(id, "おはよう")
        val asked = say(id, "Tama のこと忘れて")
        reply(id, "タマの話を忘れていい？")
        say(id, "いいよ")
        reply(id, "分かった")
        suspend fun find() = repository.searchMessages(listOf("タマ", "tama"), 10).getOrThrow()
        assertEquals(3, find().size)
        assertEquals(
            1,
            repository.searchMessages(listOf("タマ"), 10, before = asked).getOrThrow().size
        )
        assertEquals(1, repository.searchMessages(listOf("タマ"), 1).getOrThrow().size)

        repository.forgetMessages(listOf(first), asked).getOrThrow()
        assertTrue(find().isEmpty())
        assertTrue(repository.findMessages(listOf(first)).getOrThrow().isEmpty())
        assertEquals(
            listOf("おはよう", "いいよ", "分かった"),
            repository.observeMessages(id).first().map { it.text }
        )
        assertTrue(repository.observeEarlierMessages(id, 5).first().isEmpty())
        assertEquals(
            listOf(id to 2),
            repository.observeSessions().first().map {
                it.id to
                    it.utterances
            }
        )
        val kept = withContext(Dispatchers.IO) {
            database.query("SELECT COUNT(*) FROM messages", null).use {
                it.moveToFirst()
                it.getInt(0)
            }
        }
        assertEquals(6, kept)
    }

    /**
     * 番号：TEST-MEM-21
     * 確かめること：忘れた話が入った要約が捨てられ、まとめている途中のものも保存されないこと。
     * 成功の条件：要約より後の行を忘れても、要約は残る。元の行か前の要約が消えていたら、保存は失敗する。
     */
    @Test
    fun forgetMessages_dropsSummaryWithThem() = runTest {
        val id = repository.currentSession(today).getOrThrow().id
        val rows = listOf("一", "二", "三", "四").map { say(id, it) }
        suspend fun summary() = repository.observeSession(id).first()?.summary
        repository.saveSummary(id, "一と二", rows[1], rows.take(2)).getOrThrow()

        repository.forgetMessages(listOf(rows[3]), null).getOrThrow()
        assertEquals("一と二", summary())
        repository.forgetMessages(listOf(rows[0]), null).getOrThrow()
        assertNull(summary())
        assertNull(repository.observeSession(id).first()?.summarizedMessageId)

        assertTrue(repository.saveSummary(id, "古い", rows[1], rows.take(2)).isFailure)
        val stale = repository.saveSummary(id, "古い", rows[2], listOf(rows[2]), basedOn = rows[1])
        assertTrue(stale.isFailure)
        assertNull(summary())
    }

    // endregion

    // region 会話が始まっているか

    /**
     * 番号：TEST-TWIN-08
     * 確かめること：発言か返事の行が 1 つでもあれば、もう会話が始まっているとみなすこと。
     * 成功の条件：何もなければ false。失敗した返事だけでも true。
     */
    @Test
    fun hasMessages_countsFailedReply() = runTest {
        val session = repository.currentSession(today).getOrThrow().id
        assertEquals(false, repository.hasMessages().getOrThrow())
        val failed = MessageStatus.FAILED
        repository.addMessage(
            NewMessage(session, clock.now(), Speaker.AI, InputKind.TEXT, "文", failed)
        ).getOrThrow()
        assertEquals(true, repository.hasMessages().getOrThrow())
    }

    // endregion
}
