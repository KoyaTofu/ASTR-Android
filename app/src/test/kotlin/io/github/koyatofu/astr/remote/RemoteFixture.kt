package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import io.github.koyatofu.astr.data.usage.FakeUsageRepository
import io.github.koyatofu.astr.entry.EventWatcher
import io.github.koyatofu.astr.feature.alarm.TimerFixture
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.feature.quietmode.QuietFixture
import kotlinx.coroutines.CoroutineScope

/** 本物の機能とリモコンに、フェイクの部品とデータをつないだもの。 */
class RemoteFixture(
    val clock: FakeClock = FakeClock(QuietFixture.at("09:00")),
    val settings: FakeSettingsRepository = FakeSettingsRepository(),
    val llm: FakeLlmClient = FakeLlmClient(),
    mode: ModeController = ModeController(clock)
) {
    val quietParts = QuietFixture(clock, mode)
    val quiet = quietParts.feature
    val timetables = quietParts.timetables
    val profile = TwinProfileFeature(settings, llm, clock)
    val timerParts = TimerFixture(clock, timetables, quietParts.waker)
    val alarms = timerParts.feature
    val log = CallLog(capacity = 50)
    val user = UserRemote(profile, quiet, alarms, log, clock)
    val events = EventRemote(profile, quiet, alarms, log, clock)
    val toolbox =
        AiToolbox(AiRemote(quiet, alarms, log, clock), quiet, alarms, clock) { QuietFixture.ZONE }
    val usage = FakeUsageRepository()
    val meter = UsageMeter(usage, settings, clock) { QuietFixture.ZONE }

    fun watcher(scope: CoroutineScope) = EventWatcher(
        events,
        scope,
        meter,
        settings,
        timetables,
        quiet,
        quietParts.mode,
        timerParts.ringer,
        clock
    )

    fun pressed(action: String) = log.entries.value.count { it.call.action == action }
}
