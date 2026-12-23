package io.github.koyatofu.astr.remote

import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Caller
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.arch.remote.Remote
import io.github.koyatofu.astr.core.ai.ApiKey
import io.github.koyatofu.astr.data.memory.MemoryCategory
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.TwinColor
import io.github.koyatofu.astr.data.settings.TwinShape
import io.github.koyatofu.astr.data.timetable.TimetableEntry
import io.github.koyatofu.astr.feature.alarm.AlarmFeature
import io.github.koyatofu.astr.feature.memory.MemoryChange
import io.github.koyatofu.astr.feature.memory.MemoryFeature
import io.github.koyatofu.astr.feature.profile.SpeechChange
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.feature.quietmode.QuietModeFeature
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Instant

/** ユーザーが押すリモコン。画面と、声を聞く常駐サービスが使う。 */
@Singleton
class UserRemote @Inject constructor(
    private val profile: TwinProfileFeature,
    private val quiet: QuietModeFeature,
    private val alarms: AlarmFeature,
    private val memory: MemoryFeature,
    log: CallLog,
    clock: Clock
) : Remote(Caller.User, log, clock) {
    suspend fun loadProfile(): Receipt<Unit> = press("profile.load") { profile.load(it) }

    /** API キーは呼び出しの記録に残さないため、入力として渡さない。 */
    suspend fun saveApiKey(apiKey: ApiKey): Receipt<Unit> =
        press("profile.save_api_key") { profile.saveApiKey(it, apiKey) }

    suspend fun clearApiKey(): Receipt<Unit> =
        press("profile.clear_api_key") { profile.clearApiKey(it) }

    suspend fun setMonthlyBudget(yen: Int): Receipt<Unit> =
        press("profile.set_monthly_budget", yen) { profile.setMonthlyBudget(it, yen) }

    suspend fun setUsdJpyRate(rate: Int): Receipt<Unit> =
        press("profile.set_usd_jpy_rate", rate) { profile.setUsdJpyRate(it, rate) }

    suspend fun dismissBudgetNotice(): Receipt<Unit> =
        press("profile.dismiss_budget_notice") { profile.dismissBudgetNotice(it) }

    suspend fun consent(): Receipt<Unit> = press("profile.consent") { profile.consent(it) }

    /** 名前は利用者のことなので、呼び出しの記録には残さない。 */
    suspend fun setTwin(name: String, color: TwinColor, shape: TwinShape): Receipt<Unit> =
        press("profile.set_twin", color to shape) { profile.setTwin(it, name, color, shape) }

    /** 文は利用者のことなので、呼び出しの記録には残さない。 */
    suspend fun setSpeech(change: SpeechChange): Receipt<Unit> =
        press("profile.set_speech", change.politeness) { profile.setSpeech(it, change) }

    suspend fun answerPersonality(answers: PersonalityAnswers): Receipt<Unit> =
        press("profile.answer_personality") { profile.answerPersonality(it, answers) }

    suspend fun setVoiceOutside(allowed: Boolean): Receipt<Unit> =
        press("profile.set_voice_outside", allowed) { profile.setVoiceOutside(it, allowed) }

    suspend fun finishSetup(): Receipt<Unit> =
        press("profile.finish_setup") { profile.finishSetup(it) }

    suspend fun stopTimer(id: Long): Receipt<Unit> =
        press("timer.stop", id) { alarms.stopTimer(it, id) }

    /** [until] が null なら、解除するまで。 */
    suspend fun startQuietMode(until: Instant?): Receipt<Unit> =
        press("quiet.start", until) { quiet.start(it, until) }

    /** [confirmed] は、「今は聞かないモードですよ。解除する？」に OK をもらったとき。 */
    suspend fun releaseQuietMode(confirmed: Boolean): Receipt<Unit> =
        press("quiet.release", confirmed) { quiet.release(it, confirmed) }

    suspend fun saveTimetableEntry(entry: TimetableEntry): Receipt<Unit> =
        press("timetable.save_entry", entry) { alarms.saveEntry(it, entry) }

    suspend fun deleteTimetableEntry(id: Long): Receipt<Unit> =
        press("timetable.delete_entry", id) { alarms.deleteEntry(it, id) }

    suspend fun addTimetableException(date: LocalDate): Receipt<Unit> =
        press("timetable.add_exception", date) { alarms.addException(it, date) }

    suspend fun removeTimetableException(date: LocalDate): Receipt<Unit> =
        press("timetable.remove_exception", date) { alarms.removeException(it, date) }

    /** 文は利用者のことなので、呼び出しの記録には残さない。 */
    suspend fun reviseMemory(id: Long, category: MemoryCategory, text: String): Receipt<Unit> =
        press("memory.revise", id to category) {
            memory.revise(it, id, MemoryChange(category, text))
        }

    suspend fun deleteMemory(id: Long): Receipt<Unit> =
        press("memory.delete", id) { memory.delete(it, id) }

    /** [id] は、画面に出している確認待ちの番号。 */
    suspend fun confirmDeleteMemory(id: Long): Receipt<Unit> =
        press("memory.confirm_delete", id) { memory.confirmDelete(it, id) }

    suspend fun cancelDeleteMemory(): Receipt<Unit> =
        press("memory.cancel_delete") { memory.cancelDelete(it) }

    suspend fun deleteTranscript(sessionId: Long): Receipt<Unit> =
        press("memory.delete_transcript", sessionId) { memory.deleteTranscript(it, sessionId) }
}
