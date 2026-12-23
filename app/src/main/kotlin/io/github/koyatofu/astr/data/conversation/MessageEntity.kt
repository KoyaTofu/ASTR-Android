package io.github.koyatofu.astr.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlin.time.Instant

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"]
        )
    ],
    indices = [Index(value = ["session_id", "created_at"])]
)
internal data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    @ColumnInfo(name = "created_at") val createdAt: Instant,
    val speaker: Speaker,
    val input: InputKind,
    val text: String,
    val status: MessageStatus,
    val failure: FailureCause? = null,
    @ColumnInfo(name = "has_attachments") val hasAttachments: Boolean = false,
    /** 「忘れて」と頼まれた日時。入っている行は、AI に送らず、画面にも出さない。 */
    @ColumnInfo(name = "forgotten_at") val forgottenAt: Instant? = null
) {
    fun toModel() = Message(
        id = id,
        sessionId = sessionId,
        createdAt = createdAt,
        speaker = speaker,
        input = input,
        text = text,
        status = status,
        failure = failure,
        hasAttachments = hasAttachments
    )
}
