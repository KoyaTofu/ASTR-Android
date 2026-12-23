package io.github.koyatofu.astr.ui.onboarding

import io.github.koyatofu.astr.core.mode.ModeController
import io.github.koyatofu.astr.core.voice.FakeSpeechToText
import io.github.koyatofu.astr.core.voice.MicrophoneGate
import io.github.koyatofu.astr.data.settings.AstrSettings
import io.github.koyatofu.astr.data.settings.FakeSettingsRepository
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.data.settings.VoiceOutside
import io.github.koyatofu.astr.remote.RemoteFixture
import io.github.koyatofu.astr.ui.navigation.StartViewModel
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val x = RemoteFixture()
    private val ears = FakeSpeechToText(MicrophoneGate(ModeController(x.clock)) { true })
    private val saved get() = x.settings.settings.value

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(settings: SettingsRepository = x.settings) =
        OnboardingViewModel(x.user, settings, ears)

    /** 読み終えるのを待たせられる設定。 */
    private class SlowSettings(private val inner: FakeSettingsRepository) :
        SettingsRepository by inner {
        val gate = CompletableDeferred<Unit>()
        override val settings: Flow<AstrSettings> = flow {
            gate.await()
            emit(inner.settings.value)
        }
    }

    /**
     * 番号：TEST-TWIN-11
     * 確かめること：画面が順番に進み、決めたものが保存され、最後に会話の画面へ進むこと。
     * 成功の条件：6 つの順番を通り、名前、口調、答え、設定を終えた日時が残る。
     */
    @Test
    fun steps_goInOrder() = runTest(dispatcher) {
        val vm = viewModel()
        assertEquals(OnboardingStep.CONSENT, vm.uiState.value.step)
        vm.onConsent()
        assertEquals(OnboardingStep.API_KEY, vm.uiState.value.step)
        vm.onNext(OnboardingStep.API_KEY)
        assertEquals(OnboardingStep.PERMISSIONS, vm.uiState.value.step)
        // 権限の返事が 2 回届いても、名前の画面を飛ばさない
        repeat(2) { vm.onNext(OnboardingStep.PERMISSIONS) }
        vm.onChange { it.copy(name = "ルナ") }
        vm.onDecideTwin()
        assertEquals(OnboardingStep.SPEECH, vm.uiState.value.step)
        val answers = PersonalityAnswers(tempo = 1)
        vm.onChange { it.copy(politeness = Politeness.CASUAL, answers = answers) }
        vm.onDecideSpeech()
        assertEquals(OnboardingStep.TIMETABLE, vm.uiState.value.step)
        assertFalse(vm.uiState.value.finished)
        vm.onFinish()

        assertTrue(vm.uiState.value.finished)
        assertEquals(
            TwinProfile("ルナ", politeness = Politeness.CASUAL, answers = answers),
            saved.twin
        )
        assertNotNull(saved.setup.doneAt)
    }

    /**
     * 番号：TEST-TWIN-13
     * 確かめること：端末の中だけで声を文字にできないとき、権限の後に、外に送ってよいかを聞くこと。
     * 成功の条件：答えるまで次へ進まない。答えは残り、戻ってもう一度許可しても聞かない。中でできるなら聞かない。
     */
    @Test
    fun voiceOutside_isAskedAfterPermissions() = runTest(dispatcher) {
        x.user.consent()
        val vm = viewModel()
        vm.onNext(OnboardingStep.API_KEY)
        vm.onPermissionsAnswered()
        assertEquals(OnboardingStep.TWIN, vm.uiState.value.step)
        assertEquals(VoiceOutside.NOT_ASKED, saved.voiceOutside)

        vm.onBack()
        ears.worksInside = false
        vm.onPermissionsAnswered()
        assertTrue(vm.uiState.value.askingVoice)
        assertEquals(OnboardingStep.PERMISSIONS, vm.uiState.value.step)
        vm.onVoiceAnswer(false)
        assertEquals(OnboardingStep.TWIN, vm.uiState.value.step)
        assertEquals(VoiceOutside.DENIED, saved.voiceOutside)

        vm.onBack()
        vm.onPermissionsAnswered()
        assertFalse(vm.uiState.value.askingVoice)
        assertEquals(OnboardingStep.TWIN, vm.uiState.value.step)
    }

    /**
     * 番号：TEST-TWIN-11
     * 確かめること：同意の後は全部飛ばせて、何も変えずに「決める」を押しても進むこと。
     * 成功の条件：最後まで進み、名前や話し方のボタンは 1 回も押されない。
     */
    @Test
    fun steps_canBeSkipped() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onConsent()
        vm.onNext(OnboardingStep.API_KEY)
        vm.onNext(OnboardingStep.PERMISSIONS)
        vm.onDecideTwin()
        vm.onDecideSpeech()
        assertEquals(OnboardingStep.TIMETABLE, vm.uiState.value.step)
        vm.onFinish()
        assertTrue(vm.uiState.value.finished)
        listOf("set_twin", "set_speech", "answer_personality").forEach {
            assertEquals(0, x.pressed("profile.$it"))
        }
    }

    /**
     * 番号：TEST-TWIN-11
     * 確かめること：同意した後に開き直すと 2 番から始まり、戻って同意し直しても進めること。
     * 成功の条件：「もう同意している」と「もう終えている」では、理由を出さずに進む。
     */
    @Test
    fun reopened_startsFromApiKey() = runTest(dispatcher) {
        x.user.consent()
        val vm = viewModel()
        assertEquals(OnboardingStep.API_KEY, vm.uiState.value.step)
        vm.onBack()
        assertEquals(OnboardingStep.CONSENT, vm.uiState.value.step)
        vm.onConsent()
        assertEquals(OnboardingStep.API_KEY, vm.uiState.value.step)
        assertNull(vm.uiState.value.problem)

        x.user.finishSetup()
        vm.onFinish()
        assertTrue(vm.uiState.value.finished)
    }

    /**
     * 番号：TEST-TWIN-11
     * 確かめること：断られるか失敗したら、理由を出して留まり、入力が残ること。
     * 成功の条件：長い名前では進まない。直すと進む。保存できなければ会話の画面へ進まない。
     */
    @Test
    fun rejected_staysWithReason() = runTest(dispatcher) {
        val vm = viewModel()
        vm.onConsent()
        vm.onNext(OnboardingStep.API_KEY)
        vm.onNext(OnboardingStep.PERMISSIONS)
        vm.onChange { it.copy(name = "あ".repeat(21)) }
        vm.onDecideTwin()
        assertEquals(OnboardingStep.TWIN, vm.uiState.value.step)
        assertTrue("長すぎる" in vm.uiState.value.problem.orEmpty())
        assertEquals(21, vm.uiState.value.form.name.length)
        vm.onChange { it.copy(name = "ルナ") }
        vm.onDecideTwin()
        assertEquals(OnboardingStep.SPEECH, vm.uiState.value.step)
        assertNull(vm.uiState.value.problem)

        vm.onNext(OnboardingStep.SPEECH)
        x.settings.failWrites = true
        vm.onFinish()
        assertFalse(vm.uiState.value.finished)
        assertNotNull(vm.uiState.value.problem)
    }

    /**
     * 番号：TEST-TWIN-11
     * 確かめること：決めた後に戻って元に直すと、元の値が保存されること。待つ間に押しても 1 回だけになること。
     * 成功の条件：口調、名前、答えのどれも、最後に決めた値になる。
     */
    @Test
    fun backAndRevert_savesTheLastChoice() = runTest(dispatcher) {
        x.user.consent()
        val first = PersonalityAnswers(worry = 0)
        x.user.answerPersonality(first)
        val vm = viewModel()
        vm.onNext(OnboardingStep.API_KEY)
        vm.onNext(OnboardingStep.PERMISSIONS)
        vm.onChange { it.copy(name = "ルナ") }
        x.settings.writeDelay = 1.seconds
        repeat(2) { vm.onDecideTwin() }
        advanceTimeBy(2.seconds)
        x.settings.writeDelay = 0.seconds
        assertEquals(1, x.pressed("profile.set_twin"))
        assertEquals(OnboardingStep.SPEECH, vm.uiState.value.step)
        vm.onChange {
            it.copy(politeness = Politeness.CASUAL, answers = PersonalityAnswers(worry = 2))
        }
        vm.onDecideSpeech()
        assertEquals(Politeness.CASUAL, saved.twin.politeness)

        vm.onBack()
        vm.onChange { it.copy(politeness = Politeness.NONE, answers = first) }
        vm.onDecideSpeech()
        assertEquals(TwinProfile("ルナ", answers = first), saved.twin)
        assertEquals(OnboardingStep.TIMETABLE, vm.uiState.value.step)
    }

    /**
     * 番号：TEST-TWIN-11
     * 確かめること：設定が届くまでは何も出さず、届いたらどちらの画面を出すかが決まること。
     * 成功の条件：届く前は、順番も最初の画面も null。設定を終えていれば会話の画面になる。
     */
    @Test
    fun beforeSettingsArrive_showsNothing() = runTest(dispatcher) {
        val slow = SlowSettings(x.settings)
        val vm = viewModel(slow)
        val start = StartViewModel(slow)
        assertNull(vm.uiState.value.step)
        assertNull(start.needsSetup.value)
        slow.gate.complete(Unit)
        assertEquals(OnboardingStep.CONSENT, vm.uiState.value.step)
        assertEquals(true, start.needsSetup.value)

        x.user.consent()
        x.user.finishSetup()
        assertEquals(false, StartViewModel(x.settings).needsSetup.value)
        // 開いている間に終えても、最初の画面の決め方は変えない
        assertEquals(true, start.needsSetup.value)
    }
}
