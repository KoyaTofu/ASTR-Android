package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.conversation.FakeConversationRepository
import io.github.koyatofu.astr.data.memory.FakeMemoryRepository
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import io.github.koyatofu.astr.data.usage.FakeUsageRepository
import io.github.koyatofu.astr.entry.EventWatcher
import io.github.koyatofu.astr.feature.alarm.TimerFixture
import io.github.koyatofu.astr.feature.memory.MemoryFeature
import io.github.koyatofu.astr.feature.profile.SavedKeyFeature
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.feature.quietmode.QuietFixture
import kotlinx.coroutines.CoroutineScope

/** 本物の機能とリモコンに、フェイクの部品とデータをつないだもの。 */
class RemoteFixture(
    val clock: FakeClock = FakeClock(QuietFixture.at("09:00")),
    val settings: FakeSettingsRepository = FakeSettingsRepository(),
    val llm: FakeLlmClient = FakeLlmClient(),
    mode: ModeController = ModeController(clock),
    val conversations: FakeConversationRepository = FakeConversationRepository()
) {
    val quietParts = QuietFixture(clock, mode)
    val quiet = quietParts.feature
    val timetables = quietParts.timetables
    val profile = TwinProfileFeature(settings, llm, clock)
    val savedKey = SavedKeyFeature(settings, llm, clock)
    val timerParts = TimerFixture(clock, timetables, quietParts.waker)
    val alarms = timerParts.feature
    val memories = FakeMemoryRepository()
    val memory = MemoryFeature(memories, conversations, settings, clock) { QuietFixture.ZONE }
    val log = CallLog(capacity = 50)
    val user = UserRemote(profile, quiet, alarms, memory, log, clock)
    val events = EventRemote(profile, quiet, alarms, savedKey, log, clock)
    val ai = AiRemote(quiet, alarms, memory, profile, log, clock)
    val toolbox = AiToolbox(
        ai,
        quiet,
        alarms,
        MemoryTools(ai, memories, conversations) { QuietFixture.ZONE },
        SpeechTool(ai),
        clock
    ) { QuietFixture.ZONE }
    val usage = FakeUsageRepository()
    val meter = UsageMeter(usage, settings, clock) { QuietFixture.ZONE }

    fun watcher(scope: CoroutineScope) = EventWatcher(
        events,
        scope,
        meter,
        settings,
        timetables,
        quiet,
        alarms,
        savedKey,
        quietParts.mode,
        timerParts.ringer,
        clock
    )

    fun pressed(action: String) = log.entries.value.count { it.call.action == action }
}
