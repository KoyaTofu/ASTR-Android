package io.github.koyatofu.astr.data.settings

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.time.YearMonth
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStoreSettingsRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val cipher = FakeSecretCipher()

    private fun TestScope.repository(): Pair<DataStoreSettingsRepository, File> {
        val file = File(folder.root, "settings.preferences_pb")
        val store = PreferenceDataStoreFactory.create(scope = backgroundScope) { file }
        return DataStoreSettingsRepository(store, cipher) to file
    }

    // region 設定の値

    /**
     * 番号：TEST-CONV-36
     * 確かめること：何も保存していないとき、設定の値が初期値になること。
     * 成功の条件：読んだ値が、AstrSettings の初期値と同じ。
     */
    @Test
    fun settings_nothingSaved_isDefault() = runTest {
        val (repository, _) = repository()

        assertEquals(AstrSettings(), repository.settings.first())
    }

    /**
     * 番号：TEST-CONV-36
     * 確かめること：設定の値を保存し、ファイルから読み直すと、同じ値が返ること。
     * 成功の条件：書き込みに使ったものとは別の DataStore で、すべての項目が保存した値のとおりに読める。
     */
    @Test
    fun update_thenReopen_returnsSameValues() = runTest {
        val file = File(folder.root, "settings.preferences_pb")
        val changed = AstrSettings(
            model = "claude-test",
            price = ModelPrice(1, 2, 3, 4),
            dayBoundaryHour = 5,
            listenSilenceTimeout = 15.seconds,
            replyFirstSentenceTimeout = 11.seconds,
            replySentenceGapTimeout = 12.seconds,
            replyTimeout = 70.seconds,
            replyMaxTokensVoice = 512,
            replyMaxTokensText = 2_048,
            recentHistoryTurns = 24,
            summaryBatchTurns = 8,
            monthlyBudgetYen = 800,
            usdJpyRate = 155,
            budgetNotice80YearMonth = YearMonth.of(2026, 12),
            budgetNotice100YearMonth = YearMonth.of(2026, 11)
        )
        val writerScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val writer = PreferenceDataStoreFactory.create(scope = writerScope) { file }
        DataStoreSettingsRepository(writer, cipher).update { changed }.getOrThrow()
        writerScope.cancel()

        val reader = PreferenceDataStoreFactory.create(scope = backgroundScope) { file }

        assertEquals(changed, DataStoreSettingsRepository(reader, cipher).settings.first())
    }

    /**
     * 番号：TEST-TWIN-06
     * 確かめること：双子の設定とはじめての設定の進み具合が、保存して読み直しても同じ値になること。
     * 成功の条件：保存していなければ初期値。保存した値が全部そのまま返り、初期値に戻すと消える。
     */
    @Test
    fun update_twinAndSetup_roundTrip() = runTest {
        val (repository, _) = repository()
        assertEquals(TwinProfile(), repository.settings.first().twin)
        assertEquals(SetupProgress(), repository.settings.first().setup)
        val changed = AstrSettings(
            twin = TwinProfile(
                name = "ルナ",
                color = TwinColor.PURPLE,
                shape = TwinShape.DIAMOND,
                politeness = Politeness.POLITE,
                dialect = "関西弁",
                callMe = "あなた",
                replyNote = "短く",
                answers = PersonalityAnswers(0, 1, 2),
                personality = "率直な相棒"
            ),
            setup = SetupProgress(
                Instant.fromEpochMilliseconds(1_001),
                Instant.fromEpochMilliseconds(1_002),
                Instant.fromEpochMilliseconds(1_003)
            ),
            voiceOutside = VoiceOutside.DENIED
        )
        repository.update { changed }.getOrThrow()
        assertEquals(changed, repository.settings.first())

        repository.update { AstrSettings() }.getOrThrow()
        assertEquals(AstrSettings(), repository.settings.first())
    }

    /**
     * 番号：TEST-CONV-36
     * 確かめること：知らせを出した月を空に戻すと、保存先からも消えること。
     * 成功の条件：空に戻した後に読むと、どちらの月も null。
     */
    @Test
    fun update_clearNoticeYearMonths_removesThem() = runTest {
        val (repository, _) = repository()
        repository.update {
            it.copy(
                budgetNotice80YearMonth = YearMonth.of(2026, 12),
                budgetNotice100YearMonth = YearMonth.of(2026, 12)
            )
        }.getOrThrow()

        repository.update {
            it.copy(budgetNotice80YearMonth = null, budgetNotice100YearMonth = null)
        }.getOrThrow()

        val read = repository.settings.first()
        assertNull(read.budgetNotice80YearMonth)
        assertNull(read.budgetNotice100YearMonth)
    }

    // endregion

    // region API キー

    /**
     * 番号：TEST-CONV-31
     * 確かめること：保存した API キーが、保存先のファイルにそのままの形で残らないこと。
     * 成功の条件：読み直すと元の API キーが返り、ファイルの中身には API キーの文字が出てこない。
     */
    @Test
    fun saveApiKey_storesOnlyEncryptedForm() = runTest {
        val (repository, file) = repository()
        val apiKey = "sk-ant-test-0123456789"

        repository.saveApiKey(apiKey).getOrThrow()

        assertEquals(apiKey, repository.readApiKey().getOrThrow())
        assertTrue(repository.hasApiKey.first())
        assertFalse(file.readBytes().decodeToString().contains(apiKey))
    }

    /**
     * 番号：TEST-CONV-31
     * 確かめること：暗号化に失敗したとき、失敗の理由の文に API キーが出てこないこと。
     * 成功の条件：保存も読み出しも失敗し、どちらの理由の文にも API キーの文字がない。
     */
    @Test
    fun apiKeyFailure_messageDoesNotContainApiKey() = runTest {
        val (repository, _) = repository()
        val apiKey = "sk-ant-test-0123456789"
        repository.saveApiKey(apiKey).getOrThrow()
        cipher.failing = true

        val saveError = repository.saveApiKey(apiKey).exceptionOrNull()
        val readError = repository.readApiKey().exceptionOrNull()

        listOf(saveError, readError).forEach { error ->
            assertTrue(error != null)
            assertFalse(error.toString().contains(apiKey))
            assertNull(error!!.cause)
        }
    }

    /**
     * 番号：TEST-CONV-31
     * 確かめること：API キーを消すと、保存先から無くなること。
     * 成功の条件：消した後は、API キーがないと分かり、読むと null が返る。
     */
    @Test
    fun clearApiKey_removesStoredKey() = runTest {
        val (repository, _) = repository()
        repository.saveApiKey("sk-ant-test-0123456789").getOrThrow()

        repository.clearApiKey().getOrThrow()

        assertFalse(repository.hasApiKey.first())
        assertNull(repository.readApiKey().getOrThrow())
    }

    // endregion
}
