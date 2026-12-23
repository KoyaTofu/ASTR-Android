package io.github.koyatofu.astr.ui.conversation

import io.github.koyatofu.astr.data.conversation.EarlierMessage
import io.github.koyatofu.astr.data.conversation.Message
import io.github.koyatofu.astr.data.conversation.MessageStatus
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.feature.memory.PendingForget
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.frontdesk.FrontDeskState
import java.time.LocalDate

/** API キーを確かめた結果の出し方。[REJECTED] のほかは、少したつと消える。 */
enum class KeyLine { CHECKING, USABLE, UNCHECKED, REJECTED }

/** 会話の画面の状態。 */
data class ConversationUiState(
    val desk: FrontDeskState = FrontDeskState(),
    val messages: List<Message> = emptyList(),
    /** 今日より前のやりとり。見せるだけで、押せるものは付けない。 */
    val earlier: List<EarlierMessage> = emptyList(),
    /** 名前と象徴を出すための、双子の設定。 */
    val twin: TwinProfile = TwinProfile(),
    /** マイクが開いている。 */
    val microphoneInUse: Boolean = false,
    val budgetNotice: BudgetNotice? = null,
    /** 聞かないモード中の案内。 */
    val quiet: QuietBanner? = null,
    /** 聞かないモードを解除していいかを聞いている。 */
    val quietAsk: QuietAsk? = null,
    /** 保存してある API キーを確かめた結果。出すものがなければ null。 */
    val keyLine: KeyLine? = null,
    /** 声を端末の外に送ってよいかを聞いている。 */
    val askingVoice: Boolean = false,
    val timers: List<TimerRow> = emptyList(),
    /** 消していいかを聞いている記憶。 */
    val pendingForget: PendingForget? = null,
    /** ボタンが断られたか失敗したときの言葉。 */
    val problem: String? = null,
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

    /** 画面に並べるもの。前のやりとりがあるときだけ、日の変わり目を入れる。 */
    val rows: List<ChatRow> = buildList {
        earlier.filter { it.message.status != MessageStatus.PENDING }
            // 時計を戻すと同じ日付の会話が 2 つできるので、日付ではまとめない
            .groupBy { it.message.sessionId }
            .forEach { (session, talks) ->
                add(ChatRow.Day(talks.first().sessionDate, session))
                talks.forEach { (row) ->
                    add(ChatRow.Talk(Bubble(row.id, row.speaker, row.text, canRetry = false)))
                }
            }
        if (isNotEmpty()) add(ChatRow.TODAY)
        bubbles.forEach { add(ChatRow.Talk(it)) }
    }
}

/** 会話の並びの 1 行。[key] は、並びの中で重ならない。 */
sealed interface ChatRow {
    val key: String

    /** 会話の日の変わり目。[date] が null なら、今日の始まり。[sessionId] は、そこから始まる会話。 */
    data class Day(val date: LocalDate?, val sessionId: Long?) : ChatRow {
        override val key = "day:$sessionId"
    }

    data class Talk(val bubble: Bubble) : ChatRow {
        override val key = "talk:${bubble.id}"
    }

    companion object {
        val TODAY = Day(null, null)
    }
}

/** 聞かないモード中の案内。[until] が null なら、解除するまで。[byTimetable] なら時間割の聞かない時間の中。 */
data class QuietBanner(val until: String?, val byTimetable: Boolean)

/** 解除の確認を出すきっかけ。 */
enum class QuietAsk {
    /** 時間割の聞かない時間の中で「解除」を押した。 */
    RELEASE,

    /** 聞かないモード中に「話す」を押した。解除したら話し始める。 */
    TALK
}

/** 動いているタイマー。[remaining] は残り時間で、鳴っていれば null。 */
data class TimerRow(val id: Long, val label: String?, val remaining: String?)

/** 吹き出し 1 つ。[text] が空なら、返事を待っている。 */
data class Bubble(val id: Long, val speaker: Speaker, val text: String, val canRetry: Boolean)
