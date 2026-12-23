package io.github.koyatofu.astr.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import io.github.koyatofu.astr.data.dataCatching
import java.io.IOException
import java.time.YearMonth
import java.util.Base64
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** DataStore に置く設定。API キーは [SecretCipher] で暗号化した形でだけ置く。 */
internal class DataStoreSettingsRepository @Inject constructor(
    private val store: DataStore<Preferences>,
    private val cipher: SecretCipher
) : SettingsRepository {
    // 読めないときは、初期値（API キーなし）に倒す。集めている側を例外で落とさないため
    private val prefs: Flow<Preferences> = store.data.catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
    }

    override val settings: Flow<AstrSettings> = prefs.map { it.toSettings() }.distinctUntilChanged()

    override val hasApiKey: Flow<Boolean> =
        prefs.map { it[Keys.API_KEY_DATA] != null }.distinctUntilChanged()

    override suspend fun update(transform: (AstrSettings) -> AstrSettings): Result<Unit> =
        dataCatching {
            store.edit { prefs -> prefs.write(transform(prefs.toSettings())) }
        }

    override suspend fun readApiKey(): Result<String?> = secretCatching {
        val prefs = store.data.first()
        val iv = prefs[Keys.API_KEY_IV] ?: return@secretCatching null
        val data = prefs[Keys.API_KEY_DATA] ?: return@secretCatching null
        cipher.decrypt(EncryptedSecret(decode(iv), decode(data))).decodeToString()
    }

    override suspend fun saveApiKey(apiKey: String): Result<Unit> = secretCatching {
        require(apiKey.isNotBlank()) { "API キーが空" }
        val secret = cipher.encrypt(apiKey.encodeToByteArray())
        store.edit {
            it[Keys.API_KEY_IV] = encode(secret.iv)
            it[Keys.API_KEY_DATA] = encode(secret.data)
        }
    }

    override suspend fun clearApiKey(): Result<Unit> = dataCatching {
        store.edit {
            it.remove(Keys.API_KEY_IV)
            it.remove(Keys.API_KEY_DATA)
        }
    }

    // 暗号化の失敗の文に API キーが混ざらないよう、例外の種類だけを残した文に置き換える
    private suspend inline fun <T> secretCatching(crossinline block: suspend () -> T): Result<T> =
        // 端末の鍵の処理は止まることがあるので、画面のスレッドで動かさない
        dataCatching { withContext(Dispatchers.IO) { block() } }.recoverCatching { e ->
            throw IllegalStateException("API キーを扱えなかった（${e::class.simpleName}）")
        }

    private fun encode(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun decode(text: String): ByteArray = Base64.getDecoder().decode(text)

    private fun Preferences.toSettings(): AstrSettings {
        val d = AstrSettings()
        return AstrSettings(
            model = this[Keys.MODEL] ?: d.model,
            price = ModelPrice(
                inputMicroUsd = this[Keys.PRICE_INPUT] ?: d.price.inputMicroUsd,
                outputMicroUsd = this[Keys.PRICE_OUTPUT] ?: d.price.outputMicroUsd,
                cacheWriteMicroUsd = this[Keys.PRICE_CACHE_WRITE] ?: d.price.cacheWriteMicroUsd,
                cacheReadMicroUsd = this[Keys.PRICE_CACHE_READ] ?: d.price.cacheReadMicroUsd
            ),
            dayBoundaryHour = this[Keys.DAY_BOUNDARY_HOUR] ?: d.dayBoundaryHour,
            listenSilenceTimeout = seconds(Keys.LISTEN_SILENCE_SECONDS) ?: d.listenSilenceTimeout,
            replyFirstSentenceTimeout =
                seconds(Keys.REPLY_FIRST_SENTENCE_SECONDS) ?: d.replyFirstSentenceTimeout,
            replySentenceGapTimeout =
                seconds(Keys.REPLY_SENTENCE_GAP_SECONDS) ?: d.replySentenceGapTimeout,
            replyTimeout = seconds(Keys.REPLY_SECONDS) ?: d.replyTimeout,
            replyMaxTokensVoice = this[Keys.REPLY_MAX_TOKENS_VOICE] ?: d.replyMaxTokensVoice,
            replyMaxTokensText = this[Keys.REPLY_MAX_TOKENS_TEXT] ?: d.replyMaxTokensText,
            recentHistoryTurns = this[Keys.RECENT_HISTORY_TURNS] ?: d.recentHistoryTurns,
            summaryBatchTurns = this[Keys.SUMMARY_BATCH_TURNS] ?: d.summaryBatchTurns,
            monthlyBudgetYen = this[Keys.MONTHLY_BUDGET_YEN] ?: d.monthlyBudgetYen,
            usdJpyRate = this[Keys.USD_JPY_RATE] ?: d.usdJpyRate,
            budgetNotice80YearMonth = this[Keys.NOTICE_80_YEAR_MONTH]?.let(YearMonth::parse),
            budgetNotice100YearMonth = this[Keys.NOTICE_100_YEAR_MONTH]?.let(YearMonth::parse),
            twin = toTwin(),
            setup = SetupProgress(
                consentedAt = instant(Keys.CONSENTED_AT),
                doneAt = instant(Keys.SETUP_DONE_AT),
                introducedAt = instant(Keys.INTRODUCED_AT)
            ),
            voiceOutside =
                VoiceOutside.entries.find { it.name == this[Keys.VOICE_OUTSIDE] } ?: d.voiceOutside
        )
    }

    private fun Preferences.toTwin(): TwinProfile {
        val d = TwinProfile()
        return TwinProfile(
            name = this[Keys.TWIN_NAME],
            color = TwinColor.entries.find { it.name == this[Keys.TWIN_COLOR] } ?: d.color,
            shape = TwinShape.entries.find { it.name == this[Keys.TWIN_SHAPE] } ?: d.shape,
            politeness =
                Politeness.entries.find { it.name == this[Keys.POLITENESS] } ?: d.politeness,
            dialect = this[Keys.DIALECT],
            callMe = this[Keys.CALL_ME],
            replyNote = this[Keys.REPLY_NOTE],
            answers = PersonalityAnswers(
                worry = this[Keys.ANSWER_WORRY],
                tempo = this[Keys.ANSWER_TEMPO],
                disagreement = this[Keys.ANSWER_DISAGREEMENT]
            ),
            personality = this[Keys.PERSONALITY]
        )
    }

    private fun Preferences.instant(key: Preferences.Key<Long>): Instant? =
        this[key]?.let(Instant::fromEpochMilliseconds)

    private fun Preferences.seconds(key: Preferences.Key<Long>): Duration? = this[key]?.seconds

    private fun MutablePreferences.write(s: AstrSettings) {
        this[Keys.MODEL] = s.model
        this[Keys.PRICE_INPUT] = s.price.inputMicroUsd
        this[Keys.PRICE_OUTPUT] = s.price.outputMicroUsd
        this[Keys.PRICE_CACHE_WRITE] = s.price.cacheWriteMicroUsd
        this[Keys.PRICE_CACHE_READ] = s.price.cacheReadMicroUsd
        this[Keys.DAY_BOUNDARY_HOUR] = s.dayBoundaryHour
        this[Keys.LISTEN_SILENCE_SECONDS] = s.listenSilenceTimeout.inWholeSeconds
        this[Keys.REPLY_FIRST_SENTENCE_SECONDS] = s.replyFirstSentenceTimeout.inWholeSeconds
        this[Keys.REPLY_SENTENCE_GAP_SECONDS] = s.replySentenceGapTimeout.inWholeSeconds
        this[Keys.REPLY_SECONDS] = s.replyTimeout.inWholeSeconds
        this[Keys.REPLY_MAX_TOKENS_VOICE] = s.replyMaxTokensVoice
        this[Keys.REPLY_MAX_TOKENS_TEXT] = s.replyMaxTokensText
        this[Keys.RECENT_HISTORY_TURNS] = s.recentHistoryTurns
        this[Keys.SUMMARY_BATCH_TURNS] = s.summaryBatchTurns
        this[Keys.MONTHLY_BUDGET_YEN] = s.monthlyBudgetYen
        this[Keys.USD_JPY_RATE] = s.usdJpyRate
        setOrRemove(Keys.NOTICE_80_YEAR_MONTH, s.budgetNotice80YearMonth?.toString())
        setOrRemove(Keys.NOTICE_100_YEAR_MONTH, s.budgetNotice100YearMonth?.toString())
        write(s.twin)
        setOrRemove(Keys.CONSENTED_AT, s.setup.consentedAt?.toEpochMilliseconds())
        setOrRemove(Keys.SETUP_DONE_AT, s.setup.doneAt?.toEpochMilliseconds())
        setOrRemove(Keys.INTRODUCED_AT, s.setup.introducedAt?.toEpochMilliseconds())
        this[Keys.VOICE_OUTSIDE] = s.voiceOutside.name
    }

    private fun MutablePreferences.write(twin: TwinProfile) {
        setOrRemove(Keys.TWIN_NAME, twin.name)
        this[Keys.TWIN_COLOR] = twin.color.name
        this[Keys.TWIN_SHAPE] = twin.shape.name
        this[Keys.POLITENESS] = twin.politeness.name
        setOrRemove(Keys.DIALECT, twin.dialect)
        setOrRemove(Keys.CALL_ME, twin.callMe)
        setOrRemove(Keys.REPLY_NOTE, twin.replyNote)
        setOrRemove(Keys.ANSWER_WORRY, twin.answers.worry)
        setOrRemove(Keys.ANSWER_TEMPO, twin.answers.tempo)
        setOrRemove(Keys.ANSWER_DISAGREEMENT, twin.answers.disagreement)
        setOrRemove(Keys.PERSONALITY, twin.personality)
    }

    private fun <T> MutablePreferences.setOrRemove(key: Preferences.Key<T>, value: T?) {
        if (value == null) remove(key) else this[key] = value
    }

    private object Keys {
        val API_KEY_IV = stringPreferencesKey("api_key_iv")
        val API_KEY_DATA = stringPreferencesKey("api_key_data")
        val MODEL = stringPreferencesKey("model")
        val PRICE_INPUT = longPreferencesKey("price_input_micro_usd")
        val PRICE_OUTPUT = longPreferencesKey("price_output_micro_usd")
        val PRICE_CACHE_WRITE = longPreferencesKey("price_cache_write_micro_usd")
        val PRICE_CACHE_READ = longPreferencesKey("price_cache_read_micro_usd")
        val DAY_BOUNDARY_HOUR = intPreferencesKey("day_boundary_hour")
        val LISTEN_SILENCE_SECONDS = longPreferencesKey("listen_silence_timeout_seconds")
        val REPLY_FIRST_SENTENCE_SECONDS =
            longPreferencesKey("reply_first_sentence_timeout_seconds")
        val REPLY_SENTENCE_GAP_SECONDS = longPreferencesKey("reply_sentence_gap_timeout_seconds")
        val REPLY_SECONDS = longPreferencesKey("reply_timeout_seconds")
        val REPLY_MAX_TOKENS_VOICE = intPreferencesKey("reply_max_tokens_voice")
        val REPLY_MAX_TOKENS_TEXT = intPreferencesKey("reply_max_tokens_text")
        val RECENT_HISTORY_TURNS = intPreferencesKey("recent_history_turns")
        val SUMMARY_BATCH_TURNS = intPreferencesKey("summary_batch_turns")
        val MONTHLY_BUDGET_YEN = intPreferencesKey("monthly_budget_yen")
        val USD_JPY_RATE = intPreferencesKey("usd_jpy_rate")
        val NOTICE_80_YEAR_MONTH = stringPreferencesKey("budget_notice_80_year_month")
        val NOTICE_100_YEAR_MONTH = stringPreferencesKey("budget_notice_100_year_month")
        val TWIN_NAME = stringPreferencesKey("twin_name")
        val TWIN_COLOR = stringPreferencesKey("twin_color")
        val TWIN_SHAPE = stringPreferencesKey("twin_shape")
        val POLITENESS = stringPreferencesKey("politeness")
        val DIALECT = stringPreferencesKey("dialect")
        val CALL_ME = stringPreferencesKey("call_me")
        val REPLY_NOTE = stringPreferencesKey("reply_note")
        val ANSWER_WORRY = intPreferencesKey("answer_worry")
        val ANSWER_TEMPO = intPreferencesKey("answer_tempo")
        val ANSWER_DISAGREEMENT = intPreferencesKey("answer_disagreement")
        val PERSONALITY = stringPreferencesKey("personality")
        val CONSENTED_AT = longPreferencesKey("consented_at")
        val SETUP_DONE_AT = longPreferencesKey("setup_done_at")
        val INTRODUCED_AT = longPreferencesKey("introduced_at")
        val VOICE_OUTSIDE = stringPreferencesKey("voice_outside")
    }
}
