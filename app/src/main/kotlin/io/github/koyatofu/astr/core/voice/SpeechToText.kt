package io.github.koyatofu.astr.core.voice

import kotlinx.coroutines.flow.Flow

/** 声を文字にする部品（C2-1、C2-3）。マイクは必ず [MicrophoneGate] を通して開ける。 */
interface SpeechToText {
    /** 今聞けないなら、その理由。聞けるなら null。[outside] は、声を端末の外に送ってよいか。 */
    fun problem(outside: Boolean): HearingProblem?

    /** 端末の中だけでは日本語を文字にできないと、分かっているか。分からなければ false。 */
    suspend fun needsOutside(): Boolean

    /**
     * 1 回分を聞く。[Heard.Partial] の後、残りのどれか 1 つで終わる。
     *
     * 集めるのをやめると、マイクを閉じる。声は残さず、文字だけを流す。
     * [outside] が false なら、声を端末の外に送らない。
     */
    fun listen(outside: Boolean): Flow<Heard>
}

/** 聞けない理由。 */
enum class HearingProblem {
    /** マイクの権限がない。 */
    PERMISSION,

    /** 聞かないモード中、またはモードが分からない。 */
    QUIET,

    /** 端末の中だけでは文字にできず、声を外に送ってよいと言われていない。 */
    LEAVES_DEVICE,

    /** 音声認識が使えない、ほかのアプリがマイクを使っている。 */
    UNAVAILABLE
}

/** 聞こえたこと。 */
sealed interface Heard {
    /** 話している途中の文字。 */
    data class Partial(val text: String) : Heard

    /** 話し終わった 1 回分の発言。 */
    data class Utterance(val text: String) : Heard

    /** 何も聞き取れずに、音声認識が終わった。 */
    data object Silence : Heard

    data class Failed(val problem: HearingProblem) : Heard
}
