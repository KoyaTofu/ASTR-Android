package io.github.koyatofu.astr.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import java.time.LocalDate
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
internal abstract class ConversationDao {
    @Query("SELECT * FROM chat_sessions WHERE ended_at IS NULL ORDER BY id DESC LIMIT 1")
    abstract suspend fun findOpenSession(): ChatSessionEntity?

    @Insert
    abstract suspend fun insertSession(session: ChatSessionEntity): Long

    @Query("UPDATE chat_sessions SET ended_at = :endedAt WHERE ended_at IS NULL")
    abstract suspend fun endOpenSessions(endedAt: Instant): Int

    @Query("SELECT * FROM chat_sessions WHERE id = :id")
    abstract suspend fun findSession(id: Long): ChatSessionEntity?

    /**
     * [sessionDate] の会話セッションを返す。
     *
     * 今続いている会話セッションの会話日付が [sessionDate] ならそれを返す。違えば閉じてから新しく始める。
     * 続いている会話セッションは、いつも 1 つだけにする。
     */
    @Transaction
    open suspend fun currentSession(sessionDate: LocalDate, now: Instant): ChatSessionEntity {
        findOpenSession()?.takeIf { it.sessionDate == sessionDate }?.let { return it }
        endOpenSessions(now)
        val id = insertSession(ChatSessionEntity(sessionDate = sessionDate, startedAt = now))
        return checkNotNull(findSession(id)) { "会話セッションを作れなかった" }
    }

    @Query("SELECT * FROM chat_sessions WHERE id = :id")
    abstract fun observeSession(id: Long): Flow<ChatSessionEntity?>

    @Query(
        "UPDATE chat_sessions SET summary = :summary, summarized_message_id = :until WHERE id = :id"
    )
    abstract suspend fun updateSummary(id: Long, summary: String, until: Long): Int

    @Query("SELECT session_id FROM messages WHERE id = :messageId")
    abstract suspend fun sessionOfMessage(messageId: Long): Long?

    /** 要約と、要約に入れた範囲を一緒に書き換える。範囲が別の会話セッションを指していたら、何も変えずに失敗する。 */
    @Transaction
    open suspend fun saveSummary(sessionId: Long, summary: String, until: Long) {
        require(sessionOfMessage(until) == sessionId) {
            "要約の範囲が、この会話セッションの議事録を指していない"
        }
        check(updateSummary(sessionId, summary, until) == 1) { "会話セッションが見つからない" }
    }

    @Insert
    abstract suspend fun insertMessage(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE session_id = :sessionId ORDER BY created_at, id")
    abstract fun observeMessages(sessionId: Long): Flow<List<MessageEntity>>

    /** 新しいほうから [turns] 個目の発言から後の行。発言が足りなければ、初めから。`'USER'` は [Speaker] の名前。 */
    @Query(
        """
        SELECT m.*, s.session_date AS earlier_date
        FROM messages m JOIN chat_sessions s ON s.id = m.session_id
        WHERE m.session_id != :sessionId AND m.id >= COALESCE(
            (
                SELECT id FROM messages
                WHERE session_id != :sessionId AND speaker = 'USER'
                ORDER BY id DESC LIMIT 1 OFFSET :turns - 1
            ),
            0
        )
        ORDER BY m.id
        """
    )
    abstract fun observeEarlierMessages(sessionId: Long, turns: Int): Flow<List<EarlierRow>>

    /** `'PENDING'` は [MessageStatus.PENDING] の名前。 */
    @Query(
        """
        UPDATE messages SET text = :text, status = :status, failure = :failure
        WHERE id = :id AND status = 'PENDING'
        """
    )
    abstract suspend fun finishPending(
        id: Long,
        text: String,
        status: MessageStatus,
        failure: FailureCause?
    ): Int

    /** `'FAILED'` と `'PENDING'` は [MessageStatus] の名前。 */
    @Query(
        "UPDATE messages SET status = 'FAILED', failure = :failure, text = :text WHERE status = 'PENDING'"
    )
    abstract suspend fun failAllPending(failure: FailureCause, text: String): Int

    @Query(
        """
        SELECT s.id, s.session_date, SUM(m.speaker = 'USER') AS utterances
        FROM chat_sessions s JOIN messages m ON m.session_id = s.id
        GROUP BY s.id ORDER BY s.session_date DESC, s.id DESC
        """
    )
    abstract fun observeSessions(): Flow<List<SessionSummary>>

    /** `'USER'` は [Speaker]、`'OK'` と `'CUT'` は [MessageStatus] の名前。 */
    @Query(
        "SELECT EXISTS(SELECT 1 FROM messages WHERE speaker = 'USER' OR status IN ('OK', 'CUT'))"
    )
    abstract suspend fun hasTalked(): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE session_id = :id AND status = 'PENDING')")
    abstract suspend fun hasPending(id: Long): Boolean

    @Query("DELETE FROM messages WHERE session_id = :id")
    abstract suspend fun deleteMessages(id: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :id")
    abstract suspend fun deleteSessionRow(id: Long)

    @Transaction
    open suspend fun deleteSession(id: Long, today: LocalDate): DeletedSession {
        val session = findSession(id) ?: return DeletedSession.NOT_FOUND
        if (session.sessionDate == today) return DeletedSession.TODAY
        if (hasPending(id)) return DeletedSession.WAITING
        deleteMessages(id)
        deleteSessionRow(id)
        return DeletedSession.DELETED
    }

    // region 暗号にする前の版の文章

    @Query(
        """
        SELECT id, text FROM messages
        WHERE id > :after AND text != '' AND text NOT GLOB $ENCRYPTED
        ORDER BY id LIMIT 100
        """
    )
    abstract suspend fun plainMessages(after: Long): List<PlainText>

    @Query("SELECT id, summary AS text FROM chat_sessions WHERE summary NOT GLOB $ENCRYPTED")
    abstract suspend fun plainSummaries(): List<PlainText>

    /** 読んだときの文のままの行だけを書き直す。 */
    @Query("UPDATE messages SET text = :encrypted WHERE id = :id AND text = :plain")
    abstract suspend fun replaceMessage(id: Long, plain: String, encrypted: String)

    @Query("UPDATE chat_sessions SET summary = :encrypted WHERE id = :id AND summary = :plain")
    abstract suspend fun replaceSummary(id: Long, plain: String, encrypted: String)

    // endregion
}

/** 暗号の文字列の頭の形。TextCipher と合わせる。 */
private const val ENCRYPTED =
    "'v1:[0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f][0-9a-f]:*'"

/** 議事録の行と、その会話の会話日付。 */
internal data class EarlierRow(
    @Embedded val message: MessageEntity,
    @ColumnInfo(name = "earlier_date") val sessionDate: LocalDate
)

/** 暗号になっていない文章の 1 件。 */
internal data class PlainText(val id: Long, val text: String)
