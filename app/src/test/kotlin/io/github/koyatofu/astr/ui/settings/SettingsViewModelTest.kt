package io.github.koyatofu.astr.ui.settings

import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.koyatofu.astr.arch.FakeClock
import io.github.koyatofu.astr.core.ai.ApiKeyCheck
import io.github.koyatofu.astr.core.ai.FakeLlmClient
import io.github.koyatofu.astr.core.ai.LlmFailure
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import io.github.koyatofu.astr.data.settings.SetupProgress
import io.github.koyatofu.astr.data.settings.VoiceOutside
import io.github.koyatofu.astr.data.usage.FakeUsageRepository
import io.github.koyatofu.astr.data.usage.TokenCounts
import io.github.koyatofu.astr.data.usage.UsagePurpose
import io.github.koyatofu.astr.data.usage.UsageRecord
import io.github.koyatofu.astr.feature.profile.ApiKeyStatus
import io.github.koyatofu.astr.remote.RemoteFixture
import java.time.ZoneId
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val clock = FakeClock()
    private val settings = FakeSettingsRepository()
    private val usage = FakeUsageRepository()
    private val llm = FakeLlmClient()
    private val remotes = RemoteFixture(clock, settings, llm)
    private val feature = remotes.profile
    private val remote = remotes.user
    private val meter = UsageMeter(usage, settings, clock) { ZoneId.of("Asia/Tokyo") }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.viewModel() =
        SettingsViewModel(remote, feature, remotes.savedKey, meter, this)

    // region API キー

    /**
     * 番号：TEST-CONV-21
     * 確かめること：使える API キーを保存すると、欄が空になり、クリップボードを空にするよう頼むこと。
     * 成功の条件：末尾 4 文字が出て、入力欄は空、clipboardClearRequested が true。
     */
    @Test
    fun saveApiKey_usable_clearsInputAndRequestsClipboardClear() = runTest {
        val vm = viewModel()

        vm.onApiKeyInput("sk-ant-test-abcd")
        vm.onSaveApiKey()

        val ui = vm.uiState.value
        assertEquals("abcd", ui.apiKeyTail)
        assertEquals("", ui.apiKeyInput)
        assertTrue(ui.clipboardClearRequested)
        assertFalse(ui.checking)

        vm.onClipboardCleared()
        assertFalse(vm.uiState.value.clipboardClearRequested)
    }

    /**
     * 番号：TEST-CONV-41
     * 確かめること：保存できなかったときは、打った API キーを欄に残し、理由を出すこと。
     * 成功の条件：入力欄はそのまま、理由が「API キーが使えない」、クリップボードは頼まない。
     */
    @Test
    fun saveApiKey_rejected_keepsInput() = runTest {
        llm.result = ApiKeyCheck.Invalid(LlmFailure(FailureCause.API_KEY_REJECTED, "401"))
        val vm = viewModel()

        vm.onApiKeyInput("sk-ant-typo")
        vm.onSaveApiKey()

        val ui = vm.uiState.value
        assertEquals("sk-ant-typo", ui.apiKeyInput)
        assertEquals(ApiKeyStatus.Unusable(FailureCause.API_KEY_REJECTED), ui.apiKeyStatus)
        assertFalse(ui.clipboardClearRequested)
        assertFalse(ui.saveFailed)
        assertNull(settings.storedApiKey)
    }

    /**
     * 番号：TEST-CONV-41
     * 確かめること：API キーは、確認で「消す」を選んだときだけ消えること。
     * 成功の条件：押しただけ、やめたときは残り、「消す」を選ぶと消える。
     */
    @Test
    fun clearApiKey_needsConfirmation() = runTest {
        settings.saveApiKey("sk-ant-stored-1234")
        val vm = viewModel()

        vm.onClearApiKeyClick()
        assertTrue(vm.uiState.value.confirmingClear)
        vm.onClearApiKeyDismiss()
        assertEquals("sk-ant-stored-1234", settings.storedApiKey)

        vm.onClearApiKeyClick()
        vm.onClearApiKeyConfirm()
        assertNull(settings.storedApiKey)
        assertNull(vm.uiState.value.apiKeyTail)
        assertFalse(vm.uiState.value.confirmingClear)
    }

    /**
     * 番号：TEST-CONV-43
     * 確かめること：API キーを確かめている間は、画面が触れない状態になること。
     * 成功の条件：待っている間は checking が true、終わると false になる。打ちかけの目安額も保存される。
     */
    @Test
    fun saveApiKey_checkingWhileWaiting() = runTest {
        llm.delay = 3.seconds
        settings.readDelay = 500.milliseconds
        val vm = viewModel()
        advanceUntilIdle()

        vm.onBudgetInput("800")
        vm.onApiKeyInput("sk-ant-test-abcd")
        vm.onSaveApiKey()
        // 目安額の保存が終わった直後から、確かめ終わるまでずっと触れない
        repeat(7) {
            assertTrue(vm.uiState.value.checking)
            advanceTimeBy(480.milliseconds)
        }

        advanceUntilIdle()
        assertFalse(vm.uiState.value.checking)
        assertEquals(800, settings.settings.value.monthlyBudgetYen)
    }

    /**
     * 番号：TEST-CONV-77
     * 確かめること：保存してある API キーを確かめた結果が、設定の画面に出ること。
     * 成功の条件：確かめるまでは「保存済み」で、使えると「使えます」になる。声を外に送ってよいかも変えられる。
     */
    @Test
    fun savedKeyCheck_isShown() = runTest {
        settings.update { it.copy(setup = SetupProgress(consentedAt = remotes.clock.now())) }
        settings.saveApiKey("sk-ant-1234")
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(ApiKeyStatus.NotChecked, vm.uiState.value.apiKeyStatus)
        remotes.events.checkApiKey()
        advanceUntilIdle()
        assertEquals(ApiKeyStatus.Usable, vm.uiState.value.apiKeyStatus)
        assertFalse(vm.uiState.value.checkingSavedKey)

        assertFalse(vm.uiState.value.voiceOutside)
        vm.onVoiceOutside(true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.voiceOutside)
        assertEquals(VoiceOutside.ALLOWED, settings.settings.value.voiceOutside)
        currentCoroutineContext().cancelChildren()
    }

    // endregion

    // region 目安額とドル円レート、使用量

    /**
     * 番号：TEST-CONV-40
     * 確かめること：目安額とドル円レートの欄は、保存の合図で範囲の中の値だけ保存されること。
     * 成功の条件：範囲の中の値は保存され、範囲の外の値は保存されず、欄が前の値に戻って理由が出る。
     */
    @Test
    fun commitNumbers_savesValidAndRevertsInvalid() = runTest {
        val vm = viewModel()
        assertEquals("500", vm.uiState.value.budgetInput)

        vm.onBudgetInput("1000")
        vm.onRateInput("0")
        vm.commitNumbers()
        advanceUntilIdle()

        assertEquals(1_000, settings.settings.value.monthlyBudgetYen)
        assertEquals(150, settings.settings.value.usdJpyRate)
        assertEquals("150", vm.uiState.value.rateInput)
        assertEquals(setOf(NumberField.RATE), vm.uiState.value.rejectedFields)
    }

    /**
     * 番号：TEST-CONV-40
     * 確かめること：範囲の上の端を超える値や空欄は、両方の欄とも保存せず、それぞれに理由を出すこと。
     * 成功の条件：保存は初期値のまま、欄は前の値に戻り、両方の欄が理由つきになる。
     */
    @Test
    fun commitNumbers_bothOutOfRange_bothRejected() = runTest {
        val vm = viewModel()

        vm.onBudgetInput("1000001")
        vm.onRateInput("")
        vm.commitNumbers()
        advanceUntilIdle()
        vm.onRateInput("10001")
        vm.commitNumbers()
        advanceUntilIdle()

        assertEquals(500, settings.settings.value.monthlyBudgetYen)
        assertEquals(150, settings.settings.value.usdJpyRate)
        assertEquals("500", vm.uiState.value.budgetInput)
        assertEquals("150", vm.uiState.value.rateInput)
        assertEquals(setOf(NumberField.BUDGET, NumberField.RATE), vm.uiState.value.rejectedFields)
    }

    /**
     * 番号：TEST-CONV-42
     * 確かめること：画面を閉じて ViewModel が片付けられても、入れた値の保存が最後まで続くこと。
     * 成功の条件：保存に時間がかかっても、ViewModel を片付けた後に新しい目安額が保存される。
     */
    @Test
    fun commitNumbers_continuesAfterScreenCloses() = runTest {
        settings.writeDelay = 1.seconds
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(
            store,
            viewModelFactory {
                initializer {
                    SettingsViewModel(remote, feature, remotes.savedKey, meter, this@runTest)
                }
            }
        )[SettingsViewModel::class]

        vm.onBudgetInput("800")
        vm.commitNumbers()
        store.clear()
        advanceUntilIdle()

        assertEquals(800, settings.settings.value.monthlyBudgetYen)
    }

    /**
     * 番号：TEST-CONV-40
     * 確かめること：数の欄には数字だけが入ること。
     * 成功の条件：「1,5a0」と打つと「150」になる。
     */
    @Test
    fun numberInput_keepsDigitsOnly() = runTest {
        val vm = viewModel()

        vm.onRateInput("1,5a0")

        assertEquals("150", vm.uiState.value.rateInput)
    }

    /**
     * 番号：TEST-CONV-23
     * 確かめること：今月の使用量が、円と回数と目安額に対する割合で画面に出ること。
     * 成功の条件：2 ドル分（150 円/ドルで 300 円）なら、目安額 500 円の 60%。
     */
    @Test
    fun usage_showsYenCallsAndPercent() = runTest {
        usage.add(
            UsageRecord(clock.now, UsagePurpose.CONVERSATION, "m", TokenCounts(), 2_000_000)
        )
        val vm = viewModel()

        val ui = vm.uiState.value
        assertEquals(300L, ui.usage?.yen)
        assertEquals(1, ui.usage?.calls)
        assertEquals(60, ui.usagePercent)
    }

    // endregion
}
