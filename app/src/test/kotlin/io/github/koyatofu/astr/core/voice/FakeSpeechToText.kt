package io.github.koyatofu.astr.core.voice

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart

/** テスト用の耳。[hear] で渡したことが聞こえる。マイクは本物の [MicrophoneGate] を通す。 */
class FakeSpeechToText(private val gate: MicrophoneGate) : SpeechToText {
    private var sounds = Channel<Heard>(Channel.UNLIMITED)

    /** マイクが開いているか。 */
    var open = false
        private set

    /** マイクを開けた回数。 */
    var opened = 0
        private set

    /** 端末の中だけで声を文字にできるか。 */
    var worksInside = true

    override fun problem(outside: Boolean): HearingProblem? = gate.problem()
        ?: HearingProblem.LEAVES_DEVICE.takeIf { !worksInside && !outside }

    override suspend fun needsOutside(): Boolean = !worksInside

    override fun listen(outside: Boolean): Flow<Heard> = gate.guard {
        sounds = Channel(Channel.UNLIMITED)
        flow { for (heard in sounds) emit(heard) }
            .onStart {
                open = true
                opened++
            }
            .onCompletion { open = false }
    }

    fun hear(heard: Heard) {
        sounds.trySend(heard)
    }
}
