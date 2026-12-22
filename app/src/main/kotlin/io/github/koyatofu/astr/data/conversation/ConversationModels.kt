package io.github.koyatofu.astr.data.conversation

import androidx.room.ColumnInfo
import java.time.LocalDate
import kotlin.time.Instant

/**
 * 会話セッション。続けて話している往復のまとまりで、要約を共有する単位。
 *
 * 今は日の区切りで切り替える。[endedAt] が null なら、今続いている会話セッション。
 */
data class ChatSession(
    val id: Long,
    val sessionDate: LocalDate,
    val startedAt: Instant,
    val endedAt: Instant?,
    val summary: String?,
    val summarizedMessageId: Long?
)

/** 議事録の一覧の 1 件。[utterances] は、利用者の発言の数。 */
data class SessionSummary(
    val id: Long,
    @ColumnInfo(name = "session_date") val sessionDate: LocalDate,
    val utterances: Int
)

/** 会話セッションを消そうとした結果。 */
enum class DeletedSession {
    DELETED,

    /** 今日の会話なので、消さなかった。 */
    TODAY,

    /** 返事待ちの行があるので、消さなかった。 */
    WAITING,
    NOT_FOUND
}

/** 議事録の 1 行。発言 1 つ、または返事 1 つ。 */
data class Message(
    val id: Long,
    val sessionId: Long,
    val createdAt: Instant,
    val speaker: Speaker,
    val input: InputKind,
    val text: String,
    val status: MessageStatus,
    val failure: FailureCause?,
    val hasAttachments: Boolean
)

/** 今日より前の議事録の 1 行。[sessionDate] は、その会話の会話日付。 */
data class EarlierMessage(val message: Message, val sessionDate: LocalDate)

/** 議事録に足す行。返事は、返事待ちの行として足し、終わったら [FinishedReply] で書き換える。 */
data class NewMessage(
    val sessionId: Long,
    val createdAt: Instant,
    val speaker: Speaker,
    val input: InputKind,
    val text: String,
    val status: MessageStatus
)

/** 返事待ちの行を閉じるときの中身。 */
data class FinishedReply(
    val text: String,
    val status: MessageStatus,
    val failure: FailureCause? = null
)

/**
 * 話者。リモコンの呼び出し元の種類（Caller）と同じ呼び方にそろえる。
 *
 * 議事録に保存するための型。AI に送るときは、PromptBuilder が API の呼び方（LlmMessage.Role）に変換する。
 *
 * 値の名前を文字で DB に保存する。名前を変えるときは移行が要る。
 */
enum class Speaker { USER, AI }

/**
 * 声かテキストか。返事では、声の会話中だったか。
 *
 * 値の名前を文字で DB に保存する。名前を変えるときは移行が要る。
 */
enum class InputKind { VOICE, TEXT }

/**
 * 議事録の行の状態。
 *
 * 値の名前を文字で DB に保存する。名前を変えるときは移行が要る。
 * ConversationDao の SQL が値の名前を文字で書いているので、名前を変えるときは合わせて直す。
 */
enum class MessageStatus {
    /** 返事待ち。起動時に残っていたら失敗で閉じる。 */
    PENDING,
    OK,

    /** 文の間が空き、途中で切った。 */
    CUT,
    FAILED
}

/**
 * 返事に失敗した原因。仕様書の 5 章の表に合わせる。
 *
 * 値の名前を文字で DB に保存する。名前を変えるときは移行が要る。
 */
enum class FailureCause {
    NO_NETWORK,
    DEADLINE,

    /** AI の混雑、AI 側の不具合（429、529、5xx）。 */
    UNAVAILABLE,
    API_KEY_REJECTED,
    NO_CREDIT,
    SPEND_LIMIT,
    BROKEN_RESPONSE,

    /** 返事を待つ間にアプリが終了した。起動時に返事待ちの行を閉じるときに使う。 */
    INTERRUPTED,

    /** 返事が届く前に、次の発言が来た。 */
    SUPERSEDED
}
