package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import io.github.koyatofu.astr.data.memory.NewMemory
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.feature.alarm.AlarmFeature
import io.github.koyatofu.astr.feature.memory.ForgetTargets
import io.github.koyatofu.astr.feature.memory.MemoryChange
import io.github.koyatofu.astr.feature.memory.MemoryFeature
import io.github.koyatofu.astr.feature.profile.SpeechChange
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.feature.quietmode.QuietModeFeature
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant

/** AI が押すリモコン。道具（[AiToolbox]）と進行役が使う。聞かないモードの解除のように、AI に渡さないボタンは置かない。 */
@Singleton
class AiRemote @Inject constructor(
    private val quiet: QuietModeFeature,
    private val alarms: AlarmFeature,
    private val memory: MemoryFeature,
    private val profile: TwinProfileFeature,
    log: CallLog,
    clock: Clock
) : Remote(Caller.Ai, log, clock) {
    /** 文は利用者のことなので、呼び出しの記録には残さない。 */
    suspend fun setSpeech(change: SpeechChange): Receipt<Unit> =
        press("profile.set_speech", change.politeness) { profile.setSpeech(it, change) }

    /** 進行役だけが押す。道具にはしない。[basedOn] は、AI が読んだ答え。 */
    suspend fun savePersonality(basedOn: PersonalityAnswers, text: String): Receipt<Unit> =
        press("profile.save_personality") { profile.savePersonality(it, basedOn, text) }

    /** 進行役だけが押す。道具にはしない。 */
    suspend fun finishIntroduction(): Receipt<Unit> =
        press("profile.finish_introduction") { profile.finishIntroduction(it) }

    /** [until] が null なら、解除するまで。 */
    suspend fun startQuietMode(until: Instant?): Receipt<Unit> =
        press("quiet.start", until) { quiet.start(it, until) }

    suspend fun startTimer(length: Duration, label: String?): Receipt<Unit> =
        press("timer.start", length to label) { alarms.startTimer(it, length, label) }

    /** [id] が null なら、鳴っているものを全部。 */
    suspend fun stopTimer(id: Long?): Receipt<Unit> =
        press("timer.stop", id) { alarms.stopTimer(it, id) }

    /** 文は利用者のことなので、呼び出しの記録には残さない。 */
    suspend fun addMemory(added: NewMemory): Receipt<Unit> =
        press("memory.add", added.category) { memory.add(it, added) }

    /** [answeredAt] は、双子が今答えている利用者の発言の日時。進行役が付ける。 */
    suspend fun reviseMemory(id: Long, change: MemoryChange, answeredAt: Instant?): Receipt<Unit> =
        press("memory.revise", id to change.category) {
            memory.revise(it, id, change, answeredAt)
        }

    /** 消さずに、確認待ちにする。 */
    suspend fun deleteMemory(targets: ForgetTargets): Receipt<Unit> =
        press("memory.delete", targets) { memory.deleteByAi(it, targets) }

    /** [answeredAt] は、聞いた後の利用者の発言の日時。進行役が付ける。 */
    suspend fun confirmDeleteMemory(answeredAt: Instant?): Receipt<Unit> =
        press("memory.confirm_delete", answeredAt) { memory.confirmDeleteByAi(it, answeredAt) }

    suspend fun cancelDeleteMemory(): Receipt<Unit> =
        press("memory.cancel_delete") { memory.cancelDelete(it) }
}
