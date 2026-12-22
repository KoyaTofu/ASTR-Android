package io.github.koyatofu.astr.ui.conversation

import io.github.koyatofu.astr.data.conversation.Message
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.frontdesk.FrontDeskState

/** 会話の画面の状態。 */
data class ConversationUiState(
    val desk: FrontDeskState = FrontDeskState(),
    val messages: List<Message> = emptyList(),
    /** マイクが開いている。 */
    val microphoneInUse: Boolean = false,
    val budgetNotice: BudgetNotice? = null,
    /** 送れた文字。画面は、入力欄がこれと同じなら空にして、知らせる。 */
    val sentText: String? = null
) {
    val bubbles: List<Bubble> = messages.mapIndexed { i, message ->
        val last = i == messages.lastIndex
        Bubble(
            id = message.id,
            speaker = message.speaker,
            text = when {
                message.id == desk.waiting?.id -> desk.waiting.text
                last && message.status == MessageStatus.PENDING -> desk.unsavedReply.orEmpty()
                else -> message.text
            },
            canRetry = last && message.status == MessageStatus.FAILED && desk.waiting == null
        )
    }
}

/** 吹き出し 1 つ。[text] が空なら、返事を待っている。 */
data class Bubble(val id: Long, val speaker: Speaker, val text: String, val canRetry: Boolean)
