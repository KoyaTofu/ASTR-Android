package io.github.koyatofu.astr.data.conversation

import java.time.LocalDate
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** テスト用の会話。メモリに持つだけ。失敗を試すときは [failWrites] を true にする。 */
class FakeConversationRepository : ConversationRepository {
    val sessions = MutableStateFlow<List<ChatSession>>(emptyList())
    val messages = MutableStateFlow<List<Message>>(emptyList())
    var failWrites = false

    /** 書き込みにかかる時間。 */
    var writeDelay: Duration = Duration.ZERO

    override suspend fun currentSession(sessionDate: LocalDate): Result<ChatSession> = write {
        sessions.value.lastOrNull { it.sessionDate == sessionDate }
            ?: ChatSession(sessions.value.size + 1L, sessionDate, START, null, null, null)
                .also { sessions.value += it }
    }

    override fun observeSession(id: Long): Flow<ChatSession?> =
        sessions.map { list -> list.find { it.id == id } }

    override fun observeMessages(sessionId: Long): Flow<List<Message>> =
        messages.map { list -> list.filter { it.sessionId == sessionId } }

    override suspend fun addMessage(message: NewMessage): Result<Long> = write {
        val id = messages.value.size + 1L
        messages.value += Message(
            id = id,
            sessionId = message.sessionId,
            createdAt = message.createdAt,
            speaker = message.speaker,
            input = message.input,
            text = message.text,
            status = message.status,
            failure = null,
            hasAttachments = false
        )
        id
    }

    override suspend fun finishReply(messageId: Long, reply: FinishedReply): Result<Unit> = write {
        messages.value = messages.value.map {
            if (it.id == messageId) {
                it.copy(text = reply.text, status = reply.status, failure = reply.failure)
            } else {
                it
            }
        }
    }

    override suspend fun saveSummary(
        sessionId: Long,
        summary: String,
        summarizedMessageId: Long
    ): Result<Unit> = write {
        sessions.value = sessions.value.map {
            if (it.id == sessionId) {
                it.copy(summary = summary, summarizedMessageId = summarizedMessageId)
            } else {
                it
            }
        }
    }

    override suspend fun failPendingReplies(cause: FailureCause, text: String): Result<Int> =
        write {
            val pending = messages.value.count { it.status == MessageStatus.PENDING }
            messages.value = messages.value.map {
                if (it.status == MessageStatus.PENDING) {
                    it.copy(text = text, status = MessageStatus.FAILED, failure = cause)
                } else {
                    it
                }
            }
            pending
        }

    private suspend fun <T> write(block: () -> T): Result<T> {
        delay(writeDelay)
        return if (failWrites) {
            Result.failure(IllegalStateException("書き込みに失敗した（テスト）"))
        } else {
            Result.success(block())
        }
    }

    private companion object {
        val START: Instant = Instant.fromEpochSeconds(1_800_000_000)
    }
}
