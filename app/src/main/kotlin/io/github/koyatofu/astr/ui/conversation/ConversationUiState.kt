package io.github.koyatofu.astr.ui.conversation

import io.github.koyatofu.astr.data.conversation.Message
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.feature.memory.PendingForget
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.frontdesk.FrontDeskState

/** 会話の画面の状態。 */
data class ConversationUiState(
    val desk: FrontDeskState = FrontDeskState(),
    val messages: List<Message> = emptyList(),
    /** 名前と象徴を出すための、双子の設定。 */
    val twin: TwinProfile = TwinProfile(),
    /** マイクが開いている。 */
    val microphoneInUse: Boolean = false,
    val budgetNotice: BudgetNotice? = null,
    /** 聞かないモード中の案内。 */
    val quiet: QuietBanner? = null,
    val timers: List<TimerRow> = emptyList(),
    /** 消していいかを聞いている記憶。 */
    val pendingForget: PendingForget? = null,
    /** 忘れるボタンが断られたか失敗した理由。 */
    val forgetProblem: String? = null,
    /** 「アラームとリマインダー」の権限を付けてもらう案内を出す。 */
    val needsExactAlarm: Boolean = false,
    /** 送っている最中。続けて押しても、2 回送らない。 */
    val sending: Boolean = false,
    /** 送れた文字。画面は、入力欄がこれと同じなら空にして、知らせる。 */
    val sentText: String? = null
) {
    val bubbles: List<Bubble> = messages.mapIndexedNotNull { i, message ->
        val last = i == messages.lastIndex
        val text = when {
            message.id == desk.waiting?.id -> desk.waiting.text

            message.status != MessageStatus.PENDING -> message.text

            // もう待っていない返事待ちの行は、残せなかった返事。前の発言の分は出さない
            else -> desk.unsavedReply?.takeIf { last }
        }
        text?.let {
            Bubble(
                id = message.id,
                speaker = message.speaker,
                text = it,
                canRetry = last && message.status == MessageStatus.FAILED && desk.waiting == null
            )
        }
    }
}

/** 聞かないモード中の案内。[until] が null なら、解除するまで。[releasable] でなければ時間割の聞かない時間の中。 */
data class QuietBanner(val until: String?, val releasable: Boolean)

/** 動いているタイマー。[remaining] は残り時間で、鳴っていれば null。 */
data class TimerRow(val id: Long, val label: String?, val remaining: String?)

/** 吹き出し 1 つ。[text] が空なら、返事を待っている。 */
data class Bubble(val id: Long, val speaker: Speaker, val text: String, val canRetry: Boolean)
