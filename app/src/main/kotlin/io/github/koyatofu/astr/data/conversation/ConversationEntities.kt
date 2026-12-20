package io.github.koyatofu.astr.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate
import kotlin.time.Instant

@Entity(
    tableName = "chat_sessions",
    indices = [Index(value = ["day"])]
)
internal data class ChatSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val day: LocalDate,
    @ColumnInfo(name = "started_at") val startedAt: Instant,
    @ColumnInfo(name = "ended_at") val endedAt: Instant? = null,
    val summary: String? = null,
    @ColumnInfo(name = "summarized_until") val summarizedUntil: Long? = null
) {
    fun toModel() = ChatSession(id, day, startedAt, endedAt, summary, summarizedUntil)
}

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
    val farewell: Farewell? = null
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
        hasAttachments = hasAttachments,
        farewell = farewell
    )
}
