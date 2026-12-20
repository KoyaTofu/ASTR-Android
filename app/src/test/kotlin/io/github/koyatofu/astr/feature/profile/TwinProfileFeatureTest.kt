package io.github.koyatofu.astr.feature.profile

import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.arch.remote.CallLog
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.ApiKey
import io.github.koyatofu.astr.core.ai.ApiKeyCheck
import io.github.koyatofu.astr.core.ai.LlmClient
import io.github.koyatofu.astr.core.ai.LlmEvent
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.core.ai.LlmRequest
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.settings.AstrSettings
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import io.github.koyatofu.astr.remote.UserRemote
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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
     * 番号：TEST-CONV-21
     * 確かめること：使えない API キーは保存されず、理由が出ること。前の API キーは残ること。
     * 成功の条件：保存されている API キーと末尾 4 文字は前のままで、理由が「API キーが使えない」になる。
     */
    @Test
    fun saveApiKey_rejected_keepsPreviousAndShowsCause() = runTest {
        remote.saveApiKey(ApiKey("sk-ant-old-wxyz"))
        llm.result = ApiKeyCheck.Invalid(LlmFailure(FailureCause.API_KEY_REJECTED, "401"))

        val receipt = remote.saveApiKey(ApiKey("sk-ant-wrong-0000"))

        assertEquals(Receipt.Done(Unit), receipt)
        assertEquals("sk-ant-old-wxyz", settings.storedApiKey)
        assertEquals("wxyz", feature.state.apiKeyTail)
        assertEquals(
            ApiKeyStatus.Unusable(FailureCause.API_KEY_REJECTED),
            feature.state.apiKeyCheck
        )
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
     * 番号：TEST-CONV-21
     * 確かめること：確認の返事が締め切りまでに来なければ、保存せず「時間切れ」にすること。
     * 成功の条件：保存されず、理由が DEADLINE になる。
     */
    @Test
    fun saveApiKey_checkTooSlow_notSaved() = runTest {
        llm.delaySeconds = 25

        remote.saveApiKey(ApiKey("sk-ant-test-1234"))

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
     * 番号：TEST-CONV-21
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
     * 番号：TEST-CONV-21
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
     * 番号：TEST-CONV-21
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

    /** API キーの確認の結果を決めておける AI。返事の流れは使わない。 */
    private class FakeLlmClient : LlmClient {
        var result: ApiKeyCheck = ApiKeyCheck.Valid
        var delaySeconds = 0
        val checkedKeys = mutableListOf<ApiKey>()

        override fun stream(apiKey: ApiKey, request: LlmRequest): Flow<LlmEvent> = emptyFlow()

        override suspend fun checkApiKey(apiKey: ApiKey, model: String): ApiKeyCheck {
            checkedKeys += apiKey
            delay(delaySeconds.seconds)
            return result
        }
    }
}
