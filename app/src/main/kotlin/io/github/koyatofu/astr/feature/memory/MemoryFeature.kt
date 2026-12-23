package io.github.koyatofu.astr.feature.memory

import io.github.koyatofu.astr.arch.feature.ConflictPolicy
import io.github.koyatofu.astr.arch.feature.Draft
import io.github.koyatofu.astr.arch.feature.Feature
import io.github.koyatofu.astr.arch.remote.Call
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.time.toSessionDate
import io.github.koyatofu.astr.data.conversation.ConversationRepository
import io.github.koyatofu.astr.data.conversation.DeletedSession
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.memory.Memory
import io.github.koyatofu.astr.data.memory.MemoryCategory
import io.github.koyatofu.astr.data.memory.MemoryRepository
import io.github.koyatofu.astr.data.memory.NewMemory
import io.github.koyatofu.astr.data.settings.SettingsRepository
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 記憶の機能（F-025〜F-030）。
 *
 * 覚えていることの一覧は、画面も進行役も置き場の流れを直接見る。状態に持つのは、消す前の確認待ちだけ。
 * 双子（AI）は、利用者の返事がないまま消せない。
 */
@Singleton
class MemoryFeature @Inject constructor(
    private val memories: MemoryRepository,
    private val conversations: ConversationRepository,
    private val settings: SettingsRepository,
    private val clock: Clock,
    private val zone: Provider<ZoneId>
) : Feature<MemoryState>(MemoryState(), clock, NoConflict) {
    private var timesAsked = 0L

    /** 覚える（F-025）。 */
    suspend fun add(call: Call, memory: NewMemory): Receipt<Unit> = handle(call) {
        val body = memory.text.trim()
        problemOf(body)?.let { return@handle Receipt.Rejected(it) }
        if (read().any { it.text == body }) return@handle Receipt.Rejected(KNOWN)
        val added = memory.copy(text = body, title = memory.title.toTitle())
        stored { memories.add(added, clock.now()) }.getOrThrow()
        Receipt.Done(Unit)
    }

    private fun String?.toTitle() = this?.trim()?.take(TITLE_LENGTH)?.ifEmpty { null }

    /**
     * 直す（F-026）。1 つ前の文を残すので、戻せる。確認待ちの記憶を直したら、消すのをやめる。
     *
     * [answeredAt] は、双子が今答えている利用者の発言の日時。利用者が画面で直すときは null。
     * 1 つの発言への返事の中で 2 回直すと、元の文が残らなくなるので断る。
     * 見出しを渡さずに文を変えたら、合わなくなった見出しを外す。
     */
    suspend fun revise(
        call: Call,
        id: Long,
        change: MemoryChange,
        answeredAt: Instant? = null
    ): Receipt<Unit> = handle(call) {
        val body = change.text.trim()
        problemOf(body)?.let { return@handle Receipt.Rejected(it) }
        val all = read()
        val old = all.find { it.id == id } ?: return@handle Receipt.Rejected(NOT_FOUND)
        val moved = old.copy(
            category = change.category,
            title = change.title.toTitle() ?: old.title.takeIf { old.text == body },
            alwaysSent = change.alwaysSent ?: old.alwaysSent
        )
        when {
            !old.readable -> return@handle Receipt.Rejected("読めないので直せない。消すことはできる")

            old.text == body && old == moved ->
                return@handle Receipt.Rejected("変わっていない")

            all.any { it.id != id && it.text == body } -> return@handle Receipt.Rejected(KNOWN)

            answeredAt != null && old.text != body && old.previousText != null &&
                old.learnedAt >= answeredAt ->
                return@handle Receipt.Rejected("今の発言への返事で、もう直した")
        }
        val revised = if (old.text == body) {
            moved
        } else {
            moved.copy(
                text = body,
                previousText = old.text,
                learnedAt = clock.now()
            )
        }
        stored { memories.update(revised) }.getOrThrow()
        forgetPending(id)
        Receipt.Done(Unit)
    }

    /** 利用者が、画面で消す（F-027）。議事録は変えない。 */
    suspend fun delete(call: Call, id: Long): Receipt<Unit> = handle(call) {
        if (read().none { it.id == id }) return@handle Receipt.Rejected(NOT_FOUND)
        stored { memories.remove(id) }.getOrThrow()
        forgetPending(id)
        Receipt.Done(Unit)
    }

    /** 双子（AI）が、記憶と議事録の行を忘れようとする（F-027）。すぐには忘れず、確認待ちにする。 */
    suspend fun deleteByAi(call: Call, targets: ForgetTargets): Receipt<Unit> = handle(call) {
        val count = targets.memoryIds.size + targets.messageIds.size
        when {
            count == 0 -> return@handle Receipt.Rejected("忘れるものがない")
            count > MAX_FORGET -> return@handle Receipt.Rejected("多すぎる。$MAX_FORGET 件ずつに分ける")
        }
        val known = read().filter { it.id in targets.memoryIds }
        val rows = stored { conversations.findMessages(targets.messageIds) }.getOrThrow()
        if (known.size != targets.memoryIds.size) return@handle Receipt.Rejected(NOT_FOUND)
        if (rows.size != targets.messageIds.size) {
            return@handle Receipt.Rejected("議事録の行が見つからない")
        }
        // 頼んだ発言も一緒に忘れるので、見せておく
        val asked = listOfNotNull(targets.askedIn?.takeIf { it !in targets.messageIds })
            .let { stored { conversations.findMessages(it) }.getOrThrow() }
        val items = known.map { ForgetItem(it.text, it.learnedAt) } +
            (rows + asked).map { ForgetItem(it.text, it.createdAt, it.speaker) }
        state = state.copy(pending = PendingForget(++timesAsked, targets, items, clock.now()))
        publish()
        Receipt.NeedsConfirmation("忘れていいか、聞く")
    }

    /** 利用者が、画面で消すのを決める（F-028）。[id] は、画面に出している確認待ちの番号。 */
    suspend fun confirmDelete(call: Call, id: Long): Receipt<Unit> = handle(call) {
        val pending = state.pending ?: return@handle Receipt.Rejected(NOTHING)
        when {
            pending.id != id -> Receipt.Rejected("確認しているものが変わった")
            pending.isExpired(clock.now()) -> expire()
            else -> remove(pending)
        }
    }

    /**
     * 双子（AI）が、消すのを決める（F-028）。
     *
     * [answeredAt] は、双子が今答えている利用者の発言の日時。聞いた後の発言でなければ、消さない。
     */
    suspend fun confirmDeleteByAi(call: Call, answeredAt: Instant?): Receipt<Unit> = handle(call) {
        val pending = state.pending ?: return@handle Receipt.Rejected(NOTHING)
        when {
            answeredAt == null || answeredAt <= pending.askedAt ->
                Receipt.Rejected("まだ利用者の返事がない")

            pending.isExpired(answeredAt) -> expire()

            else -> remove(pending)
        }
    }

    /** 消すのをやめる（F-029）。 */
    suspend fun cancelDelete(call: Call): Receipt<Unit> = handle(call) {
        if (state.pending == null) return@handle Receipt.Rejected("やめるものがない")
        state = state.copy(pending = null)
        Receipt.Done(Unit)
    }

    /** 議事録を、会話セッションごと消す（F-030）。 */
    suspend fun deleteTranscript(call: Call, sessionId: Long): Receipt<Unit> = handle(call) {
        // 日の区切りが分からないまま、今日の会話を消さない
        val config = withTimeout(STORE_LIMIT) { settings.settings.first() }
        val today = clock.now().toSessionDate(zone.get(), config.dayBoundaryHour)
        when (stored { conversations.deleteSession(sessionId, today) }.getOrThrow()) {
            DeletedSession.DELETED -> Receipt.Done(Unit)
            DeletedSession.TODAY -> Receipt.Rejected("続いている会話は、日が変わってから消せる")
            DeletedSession.WAITING -> Receipt.Rejected("返事を待っているので、後でもう一度")
            DeletedSession.NOT_FOUND -> Receipt.Rejected("会話が見つからない")
        }
    }

    // 消せなかったときは、確認待ちを残す
    private suspend fun Draft<MemoryState>.remove(pending: PendingForget): Receipt<Unit> {
        val (memoryIds, messageIds, askedIn) = pending.targets
        val left = read().map { it.id }.filter { it in memoryIds }
        if (left.isEmpty() && messageIds.isEmpty()) {
            state = state.copy(pending = null)
            return drop(NOT_FOUND)
        }
        // 途中で失敗しても、もう一度決めれば残りを続けられる
        stored { conversations.forgetMessages(messageIds, askedIn) }.getOrThrow()
        left.forEach { id -> stored { memories.remove(id) }.getOrThrow() }
        state = state.copy(pending = null)
        return Receipt.Done(Unit)
    }

    private fun Draft<MemoryState>.expire(): Receipt<Unit> {
        state = state.copy(pending = null)
        return drop("時間がたったので、もう一度頼んでもらう")
    }

    // 断っても、確認待ちがなくなったことは残す
    private fun Draft<MemoryState>.drop(reason: String): Receipt<Unit> {
        publish()
        return Receipt.Rejected(reason)
    }

    private fun Draft<MemoryState>.forgetPending(id: Long) {
        if (state.pending?.targets?.memoryIds?.contains(id) ==
            true
        ) {
            state = state.copy(pending = null)
        }
    }

    private fun problemOf(text: String): String? = when {
        text.isEmpty() -> "文がない"
        text.length > MAX_LENGTH -> "長すぎる。短くまとめる"
        else -> null
    }

    private suspend fun read(): List<Memory> = stored { memories.read() }.getOrThrow()

    private suspend fun <T> stored(action: suspend () -> Result<T>): Result<T> =
        withTimeoutOrNull(STORE_LIMIT) { action() }
            ?: Result.failure(IllegalStateException("端末の保存先が返らない"))

    companion object {
        const val MAX_LENGTH = 200
        const val TITLE_LENGTH = 30

        /** 一度に忘れられる数。確認の窓で読み切れるようにする。 */
        const val MAX_FORGET = 30
        private const val NOT_FOUND = "記憶が見つからない"
        private const val KNOWN = "もう覚えている"
        private const val NOTHING = "消すものがない"
        private val STORE_LIMIT = 2.seconds

        // 直前に利用者が画面で変えたものも、頼まれた双子（AI）が直せるようにする（G-075）
        private object NoConflict : ConflictPolicy() {
            override fun check(call: Call, recent: List<Call>): Receipt<Nothing>? = null
        }
    }
}

/** 記憶の機能の状態。 */
data class MemoryState(val pending: PendingForget? = null)

/** 直した後の中身。[title] と [alwaysSent] は、変えないなら null。 */
data class MemoryChange(
    val category: MemoryCategory,
    val text: String,
    val title: String? = null,
    val alwaysSent: Boolean? = null
)

/** 忘れるもの。[askedIn] は「忘れて」と頼んだ発言の番号で、その発言と返事も一緒に忘れる。 */
data class ForgetTargets(
    val memoryIds: Set<Long>,
    val messageIds: List<Long> = emptyList(),
    val askedIn: Long? = null
)

/** 忘れていいかを聞くときに見せる 1 件。[speaker] が null なら、覚えていること。 */
data class ForgetItem(val text: String, val at: Instant, val speaker: Speaker? = null)

/** 忘れていいかを、利用者に聞いている途中のもの。[id] は、聞くたびに変わる。 */
data class PendingForget(
    val id: Long,
    val targets: ForgetTargets,
    val items: List<ForgetItem>,
    val askedAt: Instant
) {
    fun isExpired(at: Instant): Boolean = at - askedAt > LIMIT

    companion object {
        val LIMIT: Duration = 2.minutes
    }
}
