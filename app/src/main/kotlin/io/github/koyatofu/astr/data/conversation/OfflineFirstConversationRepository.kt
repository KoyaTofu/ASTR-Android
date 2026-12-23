package io.github.koyatofu.astr.data.conversation

import io.github.koyatofu.astr.data.crypto.TextCipher
import io.github.koyatofu.astr.data.dataCatching
import java.time.LocalDate
import javax.inject.Inject
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** 端末のデータベースだけに置く議事録。本文と要約は、暗号にして置く。 */
internal class OfflineFirstConversationRepository @Inject constructor(
    private val dao: ConversationDao,
    private val clock: Clock,
    private val cipher: TextCipher
) : ConversationRepository {
    override suspend fun currentSession(sessionDate: LocalDate): Result<ChatSession> =
        dataCatching {
            dao.currentSession(sessionDate, clock.now()).toReadable()
        }

    override fun observeSession(id: Long): Flow<ChatSession?> = dao.observeSession(id).map {
        it?.toReadable()
    }

    override fun observeMessages(sessionId: Long): Flow<List<Message>> =
        dao.observeMessages(sessionId).map { rows -> rows.map { it.toReadable() } }

    override fun observeEarlierMessages(sessionId: Long, turns: Int): Flow<List<EarlierMessage>> =
        dao.observeEarlierMessages(sessionId, turns).map { rows ->
            rows.map { EarlierMessage(it.message.toReadable(), it.sessionDate) }
        }

    override suspend fun addMessage(message: NewMessage): Result<Long> = dataCatching {
        dao.insertMessage(
            MessageEntity(
                sessionId = message.sessionId,
                createdAt = message.createdAt,
                speaker = message.speaker,
                input = message.input,
                text = message.text.encrypted(),
                status = message.status
            )
        )
    }

    override suspend fun finishReply(messageId: Long, reply: FinishedReply): Result<Unit> =
        dataCatching {
            require(reply.status != MessageStatus.PENDING) { "返事待ちのままでは閉じられない" }
            require(reply.failure in reply.status.allowedCauses()) {
                "失敗には原因を付け、途中には言い直しのときだけ付ける"
            }
            val changed = dao.finishPending(
                messageId,
                reply.text.encrypted(),
                reply.status,
                reply.failure
            )
            check(changed == 1) { "返事待ちの行ではない" }
        }

    override suspend fun saveSummary(
        sessionId: Long,
        summary: String,
        summarizedMessageId: Long,
        sources: List<Long>,
        basedOn: Long?
    ): Result<Unit> = dataCatching {
        dao.saveSummary(sessionId, summary.encrypted(), summarizedMessageId, sources, basedOn)
    }

    override suspend fun searchMessages(
        words: List<String>,
        limit: Int,
        before: Long?
    ): Result<List<Message>> = dataCatching {
        val found = mutableListOf<Message>()
        var from = before ?: Long.MAX_VALUE
        // 本文は暗号なので、読みながら探す
        while (found.size < limit) {
            val page = dao.pageBefore(from, PAGE).ifEmpty { break }
            page.map { it.toReadable() }
                .filterTo(found) { row -> words.any { row.text.contains(it, ignoreCase = true) } }
            from = page.last().id
        }
        found.take(limit)
    }

    override suspend fun findMessages(ids: List<Long>): Result<List<Message>> = dataCatching {
        dao.findMessages(ids).map { it.toReadable() }
    }

    override suspend fun forgetMessages(ids: List<Long>, askedIn: Long?): Result<Unit> =
        dataCatching { dao.forget(ids, askedIn, clock.now()) }

    override suspend fun failPendingReplies(cause: FailureCause, text: String): Result<Int> =
        dataCatching {
            dao.failAllPending(cause, text.encrypted())
        }

    override fun observeSessions(): Flow<List<SessionSummary>> = dao.observeSessions()

    override suspend fun hasMessages(): Result<Boolean> = dataCatching { dao.hasMessages() }

    override suspend fun deleteSession(id: Long, today: LocalDate): Result<DeletedSession> =
        dataCatching { dao.deleteSession(id, today) }

    override suspend fun encryptOldTexts(): Result<Unit> = dataCatching {
        dao.plainSummaries().forEach { dao.replaceSummary(it.id, it.text, it.text.encrypted()) }
        var after = 0L
        while (true) {
            val rows = dao.plainMessages(after).ifEmpty { break }
            rows.forEach { dao.replaceMessage(it.id, it.text, it.text.encrypted()) }
            after = rows.last().id
        }
    }

    private fun MessageStatus.allowedCauses(): List<FailureCause?> = when (this) {
        MessageStatus.FAILED -> FailureCause.entries
        MessageStatus.CUT -> listOf(null, FailureCause.SUPERSEDED)
        else -> listOf(null)
    }

    // 返事待ちの行の空の文字は、そのまま置く
    private suspend fun String.encrypted() = if (isEmpty()) this else cipher.encrypt(this)

    private suspend fun ChatSessionEntity.toReadable(): ChatSession {
        val plain = summary?.let { cipher.decrypt(it) }
        // 要約が読めなくなっていたら、まだ要約していないものとして扱う
        return toModel().copy(
            summary = plain,
            summarizedMessageId = summarizedMessageId.takeIf { plain != null }
        )
    }

    private suspend fun MessageEntity.toReadable(): Message =
        toModel().copy(text = cipher.decrypt(text) ?: LOST)

    private companion object {
        const val PAGE = 200
        const val LOST = "（読めなくなった発言）"
    }
}
