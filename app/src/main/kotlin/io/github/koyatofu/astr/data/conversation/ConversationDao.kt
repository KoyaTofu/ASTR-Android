package io.github.koyatofu.astr.data.conversation

import androidx.room.Dao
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
}
