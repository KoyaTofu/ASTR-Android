package io.github.koyatofu.astr.data.conversation

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import java.time.LocalDate
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
internal abstract class ConversationDao {
    @Query("SELECT * FROM conversations WHERE day = :day")
    abstract suspend fun findByDay(day: LocalDate): ConversationEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insert(conversation: ConversationEntity): Long

    /** その日の会話を返す。なければ作る。同じ日の会話は 1 つだけ。 */
    @Transaction
    open suspend fun getOrCreate(day: LocalDate, now: Instant): ConversationEntity {
        findByDay(day)?.let { return it }
        insert(ConversationEntity(day = day, createdAt = now))
        return checkNotNull(findByDay(day)) { "会話を作れなかった" }
    }

    @Query("SELECT * FROM conversations WHERE id = :id")
    abstract fun observe(id: Long): Flow<ConversationEntity?>

    @Query("UPDATE conversations SET summary = :summary, summarized_until = :until WHERE id = :id")
    abstract suspend fun updateSummary(id: Long, summary: String, until: Long): Int

    @Query("SELECT conversation_id FROM messages WHERE id = :messageId")
    abstract suspend fun conversationOfMessage(messageId: Long): Long?

    /** 要約と、要約に入れた範囲を一緒に書き換える。範囲が別の会話を指していたら、何も変えずに失敗する。 */
    @Transaction
    open suspend fun saveSummary(conversationId: Long, summary: String, until: Long) {
        require(conversationOfMessage(until) == conversationId) {
            "要約の範囲が、この会話の議事録を指していない"
        }
        check(updateSummary(conversationId, summary, until) == 1) { "会話が見つからない" }
    }

    @Insert
    abstract suspend fun insertMessage(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE conversation_id = :conversationId ORDER BY created_at, id")
    abstract fun observeMessages(conversationId: Long): Flow<List<MessageEntity>>

    @Query(
        """
        UPDATE messages SET text = :text, status = :status, failure = :failure, farewell = :farewell
        WHERE id = :id AND status = 'PENDING'
        """
    )
    abstract suspend fun finishPending(
        id: Long,
        text: String,
        status: MessageStatus,
        failure: FailureCause?,
        farewell: Farewell?
    ): Int

    @Query(
        "UPDATE messages SET status = 'FAILED', failure = :failure, text = :text WHERE status = 'PENDING'"
    )
    abstract suspend fun failAllPending(failure: FailureCause, text: String): Int
}
