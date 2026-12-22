package io.github.koyatofu.astr.frontdesk

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.core.mode.AstrMode
import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.network.FakeNetworkMonitor
import io.github.koyatofu.astr.core.voice.FakeSpeechOutput
import io.github.koyatofu.astr.core.voice.FakeSpeechToText
import io.github.koyatofu.astr.core.voice.MicrophoneGate
import io.github.koyatofu.astr.data.conversation.FakeConversationRepository
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope

/** 本物の窓口係とマイク管理に、フェイクの部品とデータをつないだもの。 */
class DeskFixture(scope: CoroutineScope) {
    val conversations = FakeConversationRepository()
    val settings = FakeSettingsRepository()
    val network = FakeNetworkMonitor()
    val clock = FakeClock()
    val mode = ModeController(clock).apply { set(AstrMode.NORMAL) }
    var micGranted = true
    val gate = MicrophoneGate(mode) { micGranted }
    val ears = FakeSpeechToText(gate)
    val mouth = FakeSpeechOutput()
    val zone: ZoneId = ZoneId.of("Asia/Tokyo")
    val desk = TwinFrontDesk(
        conversations,
        settings,
        network,
        mode,
        ears,
        mouth,
        clock,
        { zone },
        scope
    )

    val state get() = desk.state.value
    val rows get() = conversations.messages.value
    val replyId get() = checkNotNull(state.waiting).id

    /** AI と話せるように、API キーと同意をそろえる。 */
    suspend fun saveKey() {
        settings.update { it.copy(setup = it.setup.copy(consentedAt = clock.now())) }.getOrThrow()
        settings.saveApiKey("sk-ant-test-1234").getOrThrow()
    }
}
