package io.github.koyatofu.astr.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate
import kotlin.time.Instant

@Entity(
    tableName = "conversations",
    indices = [Index(value = ["day"], unique = true)]
)
internal data class ConversationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val day: LocalDate,
    val summary: String? = null,
    @ColumnInfo(name = "summarized_until") val summarizedUntil: Long? = null,
    @ColumnInfo(name = "created_at") val createdAt: Instant
) {
    fun toModel() = Conversation(id, day, summary, summarizedUntil, createdAt)
}

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["conversation_id"]
        )
    ],
    indices = [Index(value = ["conversation_id", "created_at"])]
)
internal data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "conversation_id") val conversationId: Long,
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
        conversationId = conversationId,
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
