package io.github.koyatofu.astr.entry

import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.agent.TwinAgent
import io.github.koyatofu.astr.frontdesk.TwinFrontDesk
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** アプリが動き出したときに、見張りと進行役を始める。 */
class AppStarter @Inject constructor(
    private val desk: TwinFrontDesk,
    private val agent: TwinAgent,
    private val events: EventWatcher,
    private val voiceService: VoiceServiceStarter,
    private val ringService: RingServiceStarter,
    @param:ApplicationScope private val scope: CoroutineScope
) {
    fun start() {
        scope.launch { desk.recover() }
        agent.start()
        events.start()
        voiceService.start()
        ringService.start()
    }
}
