package io.github.koyatofu.astr.frontdesk

import io.github.koyatofu.astr.core.voice.HearingProblem
import io.github.koyatofu.astr.data.conversation.FailureCause

/** 窓口係の状態。画面、進行役、常駐サービスがこれを見る。 */
data class FrontDeskState(
    val activity: Activity = Activity.IDLE,
    /** 声の会話中か。聞く、考える、話すを繰り返している間は、ずっと true。 */
    val inVoice: Boolean = false,
    /** 待っている返事。進行役は、この番号が変わったら AI に聞く。 */
    val waiting: WaitingReply? = null,
    val notice: Notice? = null,
    /** AI の失敗が続いている。次に返事が届いたら消える。 */
    val aiTrouble: Boolean = false,
    /** 会話を終えるときの、寝る意思。次の発言で消える。 */
    val sleepIntent: Boolean? = null,
    /** 聞き取っている途中の文字。議事録には残さない。 */
    val hearing: String? = null,
    /** 開いている会話セッション。 */
    val sessionId: Long? = null,
    /** 議事録に残せなかった返事。次の発言まで、画面にだけ出しておく。 */
    val unsavedReply: String? = null
)

/** 動作状態。双子が今何をしているか。 */
enum class Activity { IDLE, LISTENING, THINKING, SPEAKING }

/** 待っている返事。[id] は返事待ちの行の番号、[text] は今までに届いた文字。 */
data class WaitingReply(val id: Long, val sessionId: Long, val text: String = "")

/** 会話を続けるために、利用者に知らせること。文言は画面が決める。 */
enum class Notice {
    NO_API_KEY,
    MIC_PERMISSION,
    QUIET,
    MIC_UNAVAILABLE,

    /** 声を端末の外に送ってよいと、言われていない。 */
    VOICE_LEAVES_DEVICE,
    VOICE_OUTPUT_FAILED,
    API_KEY_REJECTED,
    NO_CREDIT,
    SPEND_LIMIT,
    STORAGE_FAILED;

    companion object {
        fun of(problem: HearingProblem): Notice = when (problem) {
            HearingProblem.PERMISSION -> MIC_PERMISSION
            HearingProblem.QUIET -> QUIET
            HearingProblem.LEAVES_DEVICE -> VOICE_LEAVES_DEVICE
            HearingProblem.UNAVAILABLE -> MIC_UNAVAILABLE
        }

        /** 1 回目からすぐ案内する失敗なら、その案内。 */
        fun of(cause: FailureCause): Notice? = when (cause) {
            FailureCause.API_KEY_REJECTED -> API_KEY_REJECTED
            FailureCause.NO_CREDIT -> NO_CREDIT
            FailureCause.SPEND_LIMIT -> SPEND_LIMIT
            else -> null
        }
    }
}
