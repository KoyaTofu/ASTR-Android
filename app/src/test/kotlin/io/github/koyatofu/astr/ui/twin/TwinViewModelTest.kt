package io.github.koyatofu.astr.ui.twin

import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.feature.profile.SpeechChange
import io.github.koyatofu.astr.remote.RemoteFixture
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TwinViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val x = RemoteFixture()
    private val twin get() = x.settings.settings.value.twin

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    /**
     * 番号：TEST-TWIN-12
     * 確かめること：変わったものだけが保存され、開いている間に双子が変えた話し方を戻さないこと。
     * 成功の条件：名前だけを変えると、名前のボタンだけが押される。何も変えずに保存しても押されない。
     */
    @Test
    fun save_sendsOnlyChanges() = runTest(dispatcher) {
        x.user.setSpeech(SpeechChange(dialect = "関西弁"))
        val vm = TwinViewModel(x.user, x.settings, this)
        assertEquals("関西弁", vm.uiState.value.form?.dialect)
        x.ai.setSpeech(SpeechChange(politeness = Politeness.CASUAL))

        vm.onChange { it.copy(name = "ルナ") }
        vm.onSave()
        assertTrue(vm.uiState.value.saved)
        assertEquals(TwinProfile("ルナ", politeness = Politeness.CASUAL, dialect = "関西弁"), twin)
        vm.onSave()
        assertEquals(1, x.pressed("profile.set_twin"))
        assertEquals(2, x.pressed("profile.set_speech"))
        assertEquals(0, x.pressed("profile.answer_personality"))
    }

    /**
     * 番号：TEST-TWIN-12
     * 確かめること：断られたら理由を出して入力が残り、ほかの変更は保存されること。
     * 成功の条件：長い名前だけが断られ、質問の答えは残る。直してもう一度押すと保存できる。
     */
    @Test
    fun save_rejected_keepsInput() = runTest(dispatcher) {
        val vm = TwinViewModel(x.user, x.settings, this)
        val answers = PersonalityAnswers(worry = 2)
        vm.onChange { it.copy(name = "あ".repeat(21), answers = answers) }
        vm.onSave()
        assertFalse(vm.uiState.value.saved)
        assertTrue("長すぎる" in vm.uiState.value.problems.single())
        assertEquals(21, vm.uiState.value.form?.name?.length)
        assertEquals(TwinProfile(answers = answers), twin)
        assertTrue(vm.uiState.value.thinking)

        x.ai.savePersonality(answers, "率直な相棒")
        assertEquals("率直な相棒", vm.uiState.value.personality)
        assertFalse(vm.uiState.value.thinking)
        vm.onChange { it.copy(name = "ルナ") }
        vm.onSave()
        assertTrue(vm.uiState.value.problems.isEmpty())
        assertEquals("ルナ", twin.name)
        assertEquals("率直な相棒", twin.personality)
        assertEquals(1, x.pressed("profile.answer_personality"))
    }

    /**
     * 番号：TEST-TWIN-12
     * 確かめること：保存を待つ間に書き足したら、保存したと出さないこと。
     * 成功の条件：前の値だけが保存され、もう一度押すと新しい値になる。
     */
    @Test
    fun save_editedWhileSaving_isNotReportedAsSaved() = runTest(dispatcher) {
        val vm = TwinViewModel(x.user, x.settings, this)
        vm.onChange { it.copy(name = "ルナ") }
        x.settings.writeDelay = 1.seconds
        vm.onSave()
        vm.onChange { it.copy(name = "ルナ 2") }
        advanceTimeBy(2.seconds)
        assertFalse(vm.uiState.value.saving)
        assertFalse(vm.uiState.value.saved)
        assertEquals("ルナ", twin.name)
        vm.onSave()
        advanceTimeBy(2.seconds)
        assertTrue(vm.uiState.value.saved)
        assertEquals("ルナ 2", twin.name)
    }
}
