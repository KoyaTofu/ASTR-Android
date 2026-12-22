package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import io.github.koyatofu.astr.feature.quietmode.QuietModeFeature
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Instant

/** AI が押すリモコン。[AiToolbox] だけが使う。聞かないモードの解除のように、AI に渡さないボタンは置かない。 */
@Singleton
class AiRemote @Inject constructor(
    private val quiet: QuietModeFeature,
    log: CallLog,
    clock: Clock
) : Remote(Caller.Ai, log, clock) {
    /** [until] が null なら、解除するまで。 */
    suspend fun startQuietMode(until: Instant?): Receipt<Unit> =
        press("quiet.start", until) { quiet.start(it, until) }
}
