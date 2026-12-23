package io.github.koyatofu.astr.ui.memory

import io.github.koyatofu.astr.data.conversation.Message
import io.github.koyatofu.astr.data.conversation.SessionSummary
import io.github.koyatofu.astr.data.memory.Memory
import io.github.koyatofu.astr.data.memory.MemoryCategory

/** 記憶の画面の 3 つの棚。 */
enum class Shelf { ABOUT_YOU, DIARY, TRANSCRIPTS }

/** 記憶の画面の状態。 */
data class MemoryUiState(
    val shelf: Shelf = Shelf.ABOUT_YOU,
    /** 双子の名前。決めていなければ null。 */
    val twinName: String? = null,
    /** null なら、まだ読めていない。 */
    val memories: List<Memory>? = null,
    val memoriesFailed: Boolean = false,
    /** null なら、まだ読めていない。 */
    val sessions: List<SessionSummary>? = null,
    val sessionsFailed: Boolean = false,
    /** 記憶を直す窓。null なら閉じている。 */
    val editing: EditingMemory? = null,
    /** 開いている議事録。null なら、一覧を見せる。 */
    val transcript: Transcript? = null,
    /** 消す前の確認の窓を出している。直す窓か、開いている議事録が対象。 */
    val confirmingDelete: Boolean = false,
    /** 断られたか失敗したときの言葉。 */
    val problem: String? = null
)

/** 直している途中の記憶。 */
data class EditingMemory(val memory: Memory, val category: MemoryCategory, val text: String)

/** 開いている議事録。[messages] が null なら、まだ読めていない。 */
data class Transcript(
    val session: SessionSummary,
    val messages: List<Message>? = null,
    val failed: Boolean = false
)
