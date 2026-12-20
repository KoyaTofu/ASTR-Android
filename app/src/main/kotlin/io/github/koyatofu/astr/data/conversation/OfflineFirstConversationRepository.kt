package io.github.koyatofu.astr.data.conversation

import io.github.koyatofu.astr.data.dataCatching
import java.time.LocalDate
import javax.inject.Inject
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 端末のデータベースだけに置く議事録。 */
internal class OfflineFirstConversationRepository @Inject constructor(
    private val dao: ConversationDao,
    private val clock: Clock
) : ConversationRepository {
    override suspend fun conversationOn(day: LocalDate): Result<Conversation> = dataCatching {
        dao.getOrCreate(day, clock.now()).toModel()
    }

    override fun observeConversation(id: Long): Flow<Conversation?> = dao.observe(id).map {
        it?.toModel()
    }

    override fun observeMessages(conversationId: Long): Flow<List<Message>> =
        dao.observeMessages(conversationId).map { rows -> rows.map { it.toModel() } }

    override suspend fun addMessage(message: NewMessage): Result<Long> = dataCatching {
        dao.insertMessage(
            MessageEntity(
                conversationId = message.conversationId,
                createdAt = message.createdAt,
                speaker = message.speaker,
                input = message.input,
                text = message.text,
                status = message.status
            )
        )
    }

    override suspend fun finishReply(messageId: Long, reply: FinishedReply): Result<Unit> =
        dataCatching {
            require(reply.status != MessageStatus.PENDING) { "返事待ちのままでは閉じられない" }
            require((reply.status == MessageStatus.FAILED) == (reply.failure != null)) {
                "失敗のときだけ原因を付ける"
            }
            val changed = dao.finishPending(
                messageId,
                reply.text,
                reply.status,
                reply.failure,
                reply.farewell
            )
            check(changed == 1) { "返事待ちの行ではない" }
        }

    override suspend fun saveSummary(
        conversationId: Long,
        summary: String,
        summarizedUntil: Long
    ): Result<Unit> = dataCatching { dao.saveSummary(conversationId, summary, summarizedUntil) }

    override suspend fun failPendingReplies(cause: FailureCause, text: String): Result<Int> =
        dataCatching {
            dao.failAllPending(cause, text)
        }
}
