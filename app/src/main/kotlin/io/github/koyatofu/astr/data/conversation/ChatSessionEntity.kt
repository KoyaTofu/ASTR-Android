package io.github.koyatofu.astr.data.conversation

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import java.time.LocalDate
import kotlin.time.Instant

@Entity(
    tableName = "chat_sessions",
    indices = [Index(value = ["session_date"])]
)
internal data class ChatSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "session_date") val sessionDate: LocalDate,
    @ColumnInfo(name = "started_at") val startedAt: Instant,
    @ColumnInfo(name = "ended_at") val endedAt: Instant? = null,
    val summary: String? = null,
    @ColumnInfo(name = "summarized_message_id") val summarizedMessageId: Long? = null
) {
    fun toModel() = ChatSession(id, sessionDate, startedAt, endedAt, summary, summarizedMessageId)
}
