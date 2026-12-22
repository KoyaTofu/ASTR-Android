package io.github.koyatofu.astr.feature.profile

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.feature.Feature
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.ApiKey
import io.github.koyatofu.astr.core.ai.ApiKeyCheck
import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.settings.AstrSettings
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import io.github.koyatofu.astr.remote.UserRemote
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TwinProfileFeatureTest {
    private val settings = FakeSettingsRepository()
    private val llm = FakeLlmClient()
    private val clock = FakeClock()
    private val log = CallLog(capacity = 50)
    private val feature = TwinProfileFeature(settings, llm, clock)
    private val remote = UserRemote(feature, log, clock)

    // region API キー

    /**
     * 番号：TEST-CONV-21
     * 確かめること：確認に成功した API キーだけが保存され、状態には末尾 4 文字だけが出ること。
     * 成功の条件：前後の空白を除いて保存され、状態の末尾 4 文字と「使えます」が出る。
     */
    @Test
    fun saveApiKey_valid_savesAndShowsTail() = runTest {
        val receipt = remote.saveApiKey(ApiKey("  sk-ant-test-1234abcd\n"))

        assertEquals(Receipt.Done(Unit), receipt)
        assertEquals("sk-ant-test-1234abcd", settings.storedApiKey)
        assertEquals("sk-ant-test-1234abcd", llm.checkedKeys.single().value)
        assertEquals("abcd", feature.state.apiKeyTail)
        assertEquals(ApiKeyStatus.Usable, feature.state.apiKeyCheck)
    }

    /**
     * 番号：TEST-CONV-47
     * 確かめること：使えない API キーは保存されず、「失敗した」と原因が返ること。
     * 成功の条件：保存されず、受付票が Failed、状態の理由が「API キーが使えない」になる。
     */
    @Test
    fun saveApiKey_unusable_failsAndShowsCause() = runTest {
        llm.result = ApiKeyCheck.Invalid(LlmFailure(FailureCause.API_KEY_REJECTED, "401"))

        val receipt = remote.saveApiKey(ApiKey("sk-ant-wrong-0000"))

        val cause = (receipt as Receipt.Failed).cause as ApiKeyUnusableException
        assertEquals(FailureCause.API_KEY_REJECTED, cause.reason)
        assertNull(settings.storedApiKey)
        assertEquals(
            TwinProfileState(
                apiKeyCheck = ApiKeyStatus.Unusable(FailureCause.API_KEY_REJECTED)
            ),
            feature.state
        )
    }

    /**
     * 番号：TEST-CONV-47
     * 確かめること：もう一度確かめ始めたら前の原因が消え、断ったときは残ること。
     * 成功の条件：空の API キーでは原因が残り、次の確認を待つ間は NotChecked になる。
     */
    @Test
    fun saveApiKey_retry_clearsPreviousCause() = runTest {
        val unusable = ApiKeyStatus.Unusable(FailureCause.API_KEY_REJECTED)
        llm.result = ApiKeyCheck.Invalid(LlmFailure(FailureCause.API_KEY_REJECTED, "401"))
        remote.saveApiKey(ApiKey("sk-ant-wrong-0000"))

        remote.saveApiKey(ApiKey(" "))
        assertEquals(unusable, feature.state.apiKeyCheck)

        llm.delay = 3.seconds
        launch { remote.saveApiKey(ApiKey("sk-ant-test-1234")) }
        runCurrent()
        assertEquals(ApiKeyStatus.NotChecked, feature.state.apiKeyCheck)
    }

    /**
     * 番号：TEST-CONV-45
     * 確かめること：保存済みのときに別の API キーを渡すと、確かめも保存もせずに断ること。
     * 成功の条件：Rejected が返り、確認は呼ばれず、保存されている API キーの末尾が状態に出る。
     */
    @Test
    fun saveApiKey_alreadySaved_rejected() = runTest {
        settings.saveApiKey("sk-ant-old-wxyz")

        val receipt = remote.saveApiKey(ApiKey("sk-ant-new-0000"))

        assertTrue(receipt is Receipt.Rejected)
        assertTrue(llm.checkedKeys.isEmpty())
        assertEquals("sk-ant-old-wxyz", settings.storedApiKey)
        assertEquals("wxyz", feature.state.apiKeyTail)
    }

    /**
     * 番号：TEST-CONV-45
     * 確かめること：保存してある API キーが復号できなければ、ないものとして書き換えられること。
     * 成功の条件：Done が返り、新しい API キーが保存される。
     */
    @Test
    fun saveApiKey_storedKeyUnreadable_overwrites() = runTest {
        settings.saveApiKey("sk-ant-old-wxyz")
        settings.failReadApiKey = true

        assertEquals(Receipt.Done(Unit), remote.saveApiKey(ApiKey("sk-ant-new-0000")))
        assertEquals("sk-ant-new-0000", settings.storedApiKey)
    }

    /**
     * 番号：TEST-CONV-46
     * 確かめること：返事を待つ間だけ「確認中」になり、どう終わっても戻ること。
     * 成功の条件：待っている間は true、成功、失敗、締め切りの後はどれも false。
     */
    @Test
    fun saveApiKey_checkingOnlyWhileWaiting() = runTest {
        val invalid = ApiKeyCheck.Invalid(LlmFailure(FailureCause.NO_NETWORK, "io"))
        for ((result, wait) in listOf(
            invalid to 1.seconds,
            ApiKeyCheck.Valid to 60.seconds,
            ApiKeyCheck.Valid to 1.seconds
        )) {
            llm.result = result
            llm.delay = wait
            val job = launch { remote.saveApiKey(ApiKey("sk-ant-test-1234")) }
            runCurrent()
            assertTrue(feature.state.checkingApiKey)

            job.join()
            assertFalse(feature.state.checkingApiKey)
        }
        assertEquals(ApiKeyStatus.Usable, feature.state.apiKeyCheck)
    }

    /**
     * 番号：TEST-CONV-48
     * 確かめること：端末への書き込みが終わらなくても、15 秒で打ち切ること。
     * 成功の条件：15 秒後に Failed が返り、確認中が false、結果が「まだ」になる。
     */
    @Test
    fun saveApiKey_writeHangs_givesUp() = runTest {
        settings.writeDelay = 60.seconds

        val receipt = remote.saveApiKey(ApiKey("sk-ant-test-1234"))

        assertTrue(receipt is Receipt.Failed)
        assertEquals(15_000L, testScheduler.currentTime)
        assertEquals(TwinProfileState(), feature.state)
    }

    /**
     * 番号：TEST-CONV-48
     * 確かめること：読み込みが終わらなければ 15 秒で打ち切り、前に読んだ値を残すこと。
     * 成功の条件：初回は読み終えていないまま、読み直しは前の状態のままで、どちらも Failed が返る。
     */
    @Test
    fun load_hangs_keepsPreviousValues() = runTest {
        settings.saveApiKey("sk-ant-stored-5678")
        settings.readDelay = 60.seconds
        assertTrue(remote.loadProfile() is Receipt.Failed)
        assertEquals(TwinProfileState(), feature.state)

        settings.readDelay = 0.seconds
        remote.loadProfile()
        val loaded = feature.state
        settings.readDelay = 60.seconds

        assertTrue(remote.loadProfile() is Receipt.Failed)
        assertEquals(loaded, feature.state)
    }

    /**
     * 番号：TEST-CONV-51
     * 確かめること：API キーを確かめている最中は、ほかのボタンが 1 秒で断られること。
     * 成功の条件：4 つのボタンがどれも Rejected（実行中）を返す。
     */
    @Test
    fun otherButtons_whileChecking_rejected() = runTest {
        llm.delay = 9.seconds
        launch { remote.saveApiKey(ApiKey("sk-ant-test-1234")) }
        runCurrent()

        val busy = Receipt.Rejected(Feature.BUSY)
        assertEquals(busy, remote.loadProfile())
        assertEquals(busy, remote.clearApiKey())
        assertEquals(busy, remote.setMonthlyBudget(1_000))
        assertEquals(busy, remote.setUsdJpyRate(155))
        assertEquals(4_000L, testScheduler.currentTime)
    }

    /**
     * 番号：TEST-CONV-21
     * 確かめること：つながらずに確かめられなかったときは保存せず、同じ API キーをすぐ試し直せること。
     * 成功の条件：1 回目は「つながらない」で保存されず、2 回目は断られずに保存される。
     */
    @Test
    fun saveApiKey_noNetwork_canRetrySameKey() = runTest {
        llm.result = ApiKeyCheck.Invalid(LlmFailure(FailureCause.NO_NETWORK, "io"))
        remote.saveApiKey(ApiKey("sk-ant-test-1234"))
        assertNull(settings.storedApiKey)
        assertEquals(ApiKeyStatus.Unusable(FailureCause.NO_NETWORK), feature.state.apiKeyCheck)

        llm.result = ApiKeyCheck.Valid
        val receipt = remote.saveApiKey(ApiKey("sk-ant-test-1234"))

        assertEquals(Receipt.Done(Unit), receipt)
        assertEquals("sk-ant-test-1234", settings.storedApiKey)
    }

    /**
     * 番号：TEST-CONV-44
     * 確かめること：確認の返事が締め切りまでに来なければ、保存せず「時間切れ」にすること。
     * 成功の条件：10 秒で Failed が返り、保存されず、理由が DEADLINE になる。
     */
    @Test
    fun saveApiKey_checkTooSlow_notSaved() = runTest {
        llm.delay = 25.seconds

        val receipt = remote.saveApiKey(ApiKey("sk-ant-test-1234"))

        assertTrue(receipt is Receipt.Failed)
        assertEquals(10_000L, testScheduler.currentTime)
        assertNull(settings.storedApiKey)
        assertEquals(ApiKeyStatus.Unusable(FailureCause.DEADLINE), feature.state.apiKeyCheck)
    }

    /**
     * 番号：TEST-CONV-21
     * 確かめること：空の API キーは確かめずに断ること。
     * 成功の条件：「断った」が返り、確認も保存もしない。
     */
    @Test
    fun saveApiKey_blank_rejectedWithoutCheck() = runTest {
        val receipt = remote.saveApiKey(ApiKey("   "))

        assertTrue(receipt is Receipt.Rejected)
        assertTrue(llm.checkedKeys.isEmpty())
        assertNull(settings.storedApiKey)
    }

    /**
     * 番号：TEST-CONV-50
     * 確かめること：API キーを消すと、保存からも状態からも消えること。
     * 成功の条件：保存された API キーと末尾 4 文字が null になる。
     */
    @Test
    fun clearApiKey_removesKeyAndTail() = runTest {
        remote.saveApiKey(ApiKey("sk-ant-test-1234"))

        val receipt = remote.clearApiKey()

        assertEquals(Receipt.Done(Unit), receipt)
        assertNull(settings.storedApiKey)
        assertNull(feature.state.apiKeyTail)
        assertEquals(ApiKeyStatus.NotChecked, feature.state.apiKeyCheck)
    }

    /**
     * 番号：TEST-CONV-50
     * 確かめること：API キーを消せなかったら、状態を変えずに失敗を返すこと。
     * 成功の条件：Failed が返り、状態が消す前と同じ。
     */
    @Test
    fun clearApiKey_writeFails_stateUnchanged() = runTest {
        remote.saveApiKey(ApiKey("sk-ant-test-1234"))
        val before = feature.state
        settings.failWrites = true

        assertTrue(remote.clearApiKey() is Receipt.Failed)
        assertEquals(before, feature.state)
    }

    /**
     * 番号：TEST-CONV-21
     * 確かめること：確認に成功しても保存に失敗したら、状態を変えずに失敗を返すこと。
     * 成功の条件：「失敗した」が返り、末尾 4 文字も確かめた結果も前のまま。
     */
    @Test
    fun saveApiKey_writeFails_stateUnchanged() = runTest {
        settings.failWrites = true

        val receipt = remote.saveApiKey(ApiKey("sk-ant-test-1234"))

        assertTrue(receipt is Receipt.Failed)
        assertNull(settings.storedApiKey)
        assertEquals(TwinProfileState(), feature.state)
    }

    /**
     * 番号：TEST-CONV-31
     * 確かめること：API キーが、呼び出しの記録と状態に出てこないこと。
     * 成功の条件：記録の文字列と状態の文字列に、API キーの本体が含まれない。
     */
    @Test
    fun saveApiKey_keyNotInCallLogOrState() = runTest {
        val secret = "sk-ant-secret-value-9876"

        remote.saveApiKey(ApiKey(secret))

        assertFalse(log.entries.value.toString().contains(secret))
        assertFalse(feature.state.toString().contains(secret))
    }

    // endregion

    // region 読み直しと、目安額・ドル円レート

    /**
     * 番号：TEST-CONV-49
     * 確かめること：保存されている値を読み直すと、末尾 4 文字と目安額とドル円レートが状態に載ること。
     * 成功の条件：読む前は loaded が false で、読んだ後は保存されている値になる。
     */
    @Test
    fun load_readsStoredValues() = runTest {
        settings.settings.value = AstrSettings(monthlyBudgetYen = 800, usdJpyRate = 140)
        settings.saveApiKey("sk-ant-stored-5678")
        assertFalse(feature.state.loaded)

        remote.loadProfile()

        assertTrue(feature.state.loaded)
        assertEquals("5678", feature.state.apiKeyTail)
        assertEquals(800, feature.state.monthlyBudgetYen)
        assertEquals(140, feature.state.usdJpyRate)
    }

    /**
     * 番号：TEST-CONV-49
     * 確かめること：API キーが読めなくても、読み直しは終わり、API キーなしとして出ること。
     * 前に確かめた結果は消えること。
     * 成功の条件：loaded が true、末尾 4 文字が null、確かめた結果が NotChecked、目安額は保存の値。
     */
    @Test
    fun load_unreadableKey_treatedAsMissing() = runTest {
        remote.saveApiKey(ApiKey("sk-ant-test-1234"))
        settings.settings.value = AstrSettings(monthlyBudgetYen = 800)
        settings.failReadApiKey = true

        val receipt = remote.loadProfile()

        assertEquals(Receipt.Done(Unit), receipt)
        assertTrue(feature.state.loaded)
        assertNull(feature.state.apiKeyTail)
        assertEquals(ApiKeyStatus.NotChecked, feature.state.apiKeyCheck)
        assertEquals(800, feature.state.monthlyBudgetYen)
    }

    /**
     * 番号：TEST-CONV-39
     * 確かめること：目安額とドル円レートを変えると、保存と状態の両方が変わること。
     * 成功の条件：設定の値と状態が、渡した値になる。
     */
    @Test
    fun setBudgetAndRate_savesAndUpdatesState() = runTest {
        assertEquals(Receipt.Done(Unit), remote.setMonthlyBudget(1_000))
        assertEquals(Receipt.Done(Unit), remote.setUsdJpyRate(155))

        assertEquals(1_000, settings.settings.value.monthlyBudgetYen)
        assertEquals(155, settings.settings.value.usdJpyRate)
        assertEquals(1_000, feature.state.monthlyBudgetYen)
        assertEquals(155, feature.state.usdJpyRate)
    }

    /**
     * 番号：TEST-CONV-39
     * 確かめること：0 以下や上限を超える値は断り、保存も状態も変えないこと。
     * 成功の条件：「断った」が返り、設定の値は初期値のまま。
     */
    @Test
    fun setBudgetAndRate_outOfRange_rejected() = runTest {
        assertTrue(remote.setMonthlyBudget(0) is Receipt.Rejected)
        assertTrue(
            remote.setUsdJpyRate(TwinProfileFeature.MAX_USD_JPY_RATE + 1) is Receipt.Rejected
        )

        assertEquals(AstrSettings(), settings.settings.value)
        assertEquals(TwinProfileState(), feature.state)
    }

    /**
     * 番号：TEST-CONV-39
     * 確かめること：保存に失敗したら、状態を変えずに失敗を返すこと。
     * 成功の条件：「失敗した」が返り、状態の目安額は初期値のまま。
     */
    @Test
    fun setMonthlyBudget_writeFails_stateUnchanged() = runTest {
        settings.failWrites = true

        val receipt = remote.setMonthlyBudget(1_000)

        assertTrue(receipt is Receipt.Failed)
        assertEquals(AstrSettings().monthlyBudgetYen, feature.state.monthlyBudgetYen)
    }

    // endregion
}
