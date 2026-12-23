package io.github.koyatofu.astr.data.conversation

import java.time.LocalDate
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/** テスト用の会話。メモリに持つだけ。失敗を試すときは [failWrites] を true にする。 */
class FakeConversationRepository : ConversationRepository {
    val sessions = MutableStateFlow<List<ChatSession>>(emptyList())
    val messages = MutableStateFlow<List<Message>>(emptyList())

    /** 忘れた印の付いた行。 */
    val forgotten = MutableStateFlow<Set<Long>>(emptySet())
    private val visible = combine(messages, forgotten) { rows, gone ->
        rows.filter { it.id !in gone }
    }
    var failWrites = false

    /** 書き込みにかかる時間。 */
    var writeDelay: Duration = Duration.ZERO

    override suspend fun currentSession(sessionDate: LocalDate): Result<ChatSession> = write {
        sessions.value.lastOrNull { it.sessionDate == sessionDate }
            ?: ChatSession(
                (
                    sessions.value.maxOfOrNull {
                        it.id
                    } ?: 0
                    ) + 1,
                sessionDate,
                START,
                null,
                null,
                null
            )
                .also { sessions.value += it }
    }

    override fun observeSession(id: Long): Flow<ChatSession?> =
        sessions.map { list -> list.find { it.id == id } }

    override fun observeMessages(sessionId: Long): Flow<List<Message>> =
        visible.map { list -> list.filter { it.sessionId == sessionId } }

    override fun observeEarlierMessages(sessionId: Long, turns: Int): Flow<List<EarlierMessage>> =
        combine(sessions, visible) { sessions, messages ->
            val rows = messages.filter { it.sessionId != sessionId }
            val first = rows.filter { it.speaker == Speaker.USER }.takeLast(turns)
                .takeIf { it.size == turns }?.first()?.id ?: 0
            rows.filter { it.id >= first }.map { row ->
                EarlierMessage(row, sessions.first { it.id == row.sessionId }.sessionDate)
            }
        }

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
        summarizedMessageId: Long,
        sources: List<Long>,
        basedOn: Long?
    ): Result<Unit> = write {
        check(sources.none { it in forgotten.value }) { "忘れた話が入っている" }
        sessions.value = sessions.value.map {
            if (it.id == sessionId) {
                it.copy(summary = summary, summarizedMessageId = summarizedMessageId)
            } else {
                it
            }
        }
    }

    override suspend fun searchMessages(
        words: List<String>,
        limit: Int,
        before: Long?
    ): Result<List<Message>> = write {
        messages.value.asReversed().filter { row ->
            row.id !in forgotten.value && row.id < (before ?: Long.MAX_VALUE) &&
                words.any { it in row.text }
        }.take(limit)
    }

    override suspend fun findMessages(ids: List<Long>): Result<List<Message>> = write {
        messages.value.filter { it.id in ids && it.id !in forgotten.value }
    }

    override suspend fun forgetMessages(ids: List<Long>, askedIn: Long?): Result<Unit> = write {
        val turn = messages.value.dropWhile { it.id != askedIn }.let { rows ->
            rows.take(1) + rows.drop(1).takeWhile { it.speaker == Speaker.AI }
        }
        forgotten.value += ids + turn.map { it.id }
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

    override fun observeSessions(): Flow<List<SessionSummary>> =
        combine(sessions, visible) { sessions, messages ->
            sessions.reversed().mapNotNull { session ->
                val rows = messages.filter { it.sessionId == session.id }
                if (rows.isEmpty()) return@mapNotNull null
                val utterances = rows.count { it.speaker == Speaker.USER }
                SessionSummary(session.id, session.sessionDate, utterances)
            }
        }

    override suspend fun hasMessages(): Result<Boolean> = write { messages.value.isNotEmpty() }

    override suspend fun deleteSession(id: Long, today: LocalDate): Result<DeletedSession> = write {
        val session = sessions.value.find { it.id == id }
        when {
            session == null -> DeletedSession.NOT_FOUND

            session.sessionDate == today -> DeletedSession.TODAY

            messages.value.any { it.sessionId == id && it.status == MessageStatus.PENDING } ->
                DeletedSession.WAITING

            else -> {
                messages.value = messages.value.filter { it.sessionId != id }
                sessions.value -= session
                DeletedSession.DELETED
            }
        }
    }

    override suspend fun encryptOldTexts(): Result<Unit> = Result.success(Unit)

    private suspend fun <T> write(block: () -> T): Result<T> {
        delay(writeDelay)
        return if (failWrites) {
            Result.failure(IllegalStateException("書き込みに失敗した（テスト）"))
        } else {
            runCatching(block)
        }
    }

    private companion object {
        val START: Instant = Instant.fromEpochSeconds(1_800_000_000)
    }
}
