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
    override suspend fun currentSession(sessionDate: LocalDate): Result<ChatSession> =
        dataCatching {
            dao.currentSession(sessionDate, clock.now()).toModel()
        }

    override fun observeSession(id: Long): Flow<ChatSession?> = dao.observeSession(id).map {
        it?.toModel()
    }

    override fun observeMessages(sessionId: Long): Flow<List<Message>> =
        dao.observeMessages(sessionId).map { rows -> rows.map { it.toModel() } }

    override suspend fun addMessage(message: NewMessage): Result<Long> = dataCatching {
        dao.insertMessage(
            MessageEntity(
                sessionId = message.sessionId,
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
                reply.failure
            )
            check(changed == 1) { "返事待ちの行ではない" }
        }

    override suspend fun saveSummary(
        sessionId: Long,
        summary: String,
        summarizedMessageId: Long
    ): Result<Unit> = dataCatching { dao.saveSummary(sessionId, summary, summarizedMessageId) }

    override suspend fun failPendingReplies(cause: FailureCause, text: String): Result<Int> =
        dataCatching {
            dao.failAllPending(cause, text)
        }
}
