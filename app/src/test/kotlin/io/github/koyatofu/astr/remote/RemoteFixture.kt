package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import io.github.koyatofu.astr.data.usage.FakeUsageRepository
import io.github.koyatofu.astr.entry.EventWatcher
import io.github.koyatofu.astr.feature.alarm.AlarmFeature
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
    val alarms = AlarmFeature(timetables, quietParts.calculator, clock)
    val log = CallLog(capacity = 50)
    val user = UserRemote(profile, quiet, alarms, log, clock)
    val events = EventRemote(profile, quiet, log, clock)
    val toolbox = AiToolbox(AiRemote(quiet, log, clock), quiet, clock) { QuietFixture.ZONE }
    val usage = FakeUsageRepository()
    val meter = UsageMeter(usage, settings, clock) { QuietFixture.ZONE }

    fun watcher(scope: CoroutineScope) =
        EventWatcher(events, scope, meter, settings, timetables, quiet, quietParts.mode, clock)

    fun pressed(action: String) = log.entries.value.count { it.call.action == action }
}
