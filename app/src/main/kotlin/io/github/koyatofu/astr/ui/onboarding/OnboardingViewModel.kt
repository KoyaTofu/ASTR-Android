package io.github.koyatofu.astr.ui.onboarding

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.koyatofu.astr.arch.caller.AstrViewModel
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.voice.SpeechToText
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.data.settings.VoiceOutside
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.remote.UserRemote
import io.github.koyatofu.astr.ui.problem
import io.github.koyatofu.astr.ui.twin.TwinForm
import io.github.koyatofu.astr.ui.twin.saveAnswers
import io.github.koyatofu.astr.ui.twin.saveSpeech
import io.github.koyatofu.astr.ui.twin.saveSymbol
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** はじめての設定の順番。 */
enum class OnboardingStep { CONSENT, API_KEY, PERMISSIONS, TWIN, SPEECH, TIMETABLE }

/** はじめての設定の画面の状態。[step] が null なら、まだ設定を読めていない。 */
data class OnboardingUiState(
    val step: OnboardingStep? = null,
    val form: TwinForm = TwinForm(),
    /** 押したボタンの受付票を待っている。 */
    val busy: Boolean = false,
    /** 断られたか失敗した理由。 */
    val problem: String? = null,
    /** 声を端末の外に送ってよいかを聞いている。 */
    val askingVoice: Boolean = false,
    /** 終わったので、会話の画面へ進む。 */
    val finished: Boolean = false
)

/** はじめての設定の画面の ViewModel。API キーの欄は、設定の画面と同じものを使う。 */
@HiltViewModel
class OnboardingViewModel @Inject constructor(
    remote: UserRemote,
    private val settings: SettingsRepository,
    private val ears: SpeechToText
) : AstrViewModel<UserRemote>(remote) {
    private val _uiState = MutableStateFlow(OnboardingUiState())
    val uiState: StateFlow<OnboardingUiState> = _uiState.asStateFlow()

    // 最後に保存した欄。これと違うものだけを保存する
    private var before = TwinForm()

    init {
        viewModelScope.launch {
            val saved = settings.settings.first()
            before = TwinForm.of(saved.twin)
            val step = if (saved.setup.consentedAt == null) {
                OnboardingStep.CONSENT
            } else {
                OnboardingStep.API_KEY
            }
            _uiState.value = OnboardingUiState(step, before)
        }
    }

    fun onConsent() = submit {
        remote.consent().problemUnless(TwinProfileFeature.ALREADY_CONSENTED)
    }

    /**
     * 「後で」と、API キーと権限の「次へ」。
     *
     * 権限の返事は遅れて届くことがあるので、もう [from] にいなければ進まない。
     */
    fun onNext(from: OnboardingStep) {
        if (_uiState.value.step == from) move(1)
    }

    /** 権限の返事が届いた。端末の中だけで声を文字にできないなら、外に送ってよいかを先に聞く。 */
    fun onPermissionsAnswered() {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true) }
        viewModelScope.launch {
            val answered = settings.settings.first().voiceOutside != VoiceOutside.NOT_ASKED
            val ask = !answered && ears.needsOutside()
            _uiState.update { it.copy(busy = false, askingVoice = ask) }
            if (!ask) onNext(OnboardingStep.PERMISSIONS)
        }
    }

    fun onVoiceAnswer(allowed: Boolean) {
        _uiState.update { it.copy(askingVoice = false) }
        submit { remote.setVoiceOutside(allowed).problem() }
    }

    fun onBack() = move(-1)

    fun onChange(change: (TwinForm) -> TwinForm) =
        _uiState.update { it.copy(form = change(it.form)) }

    fun onDecideTwin() = submit {
        val form = _uiState.value.form
        remote.saveSymbol(form, before).also { if (it == null) before = before.withSymbolOf(form) }
    }

    fun onDecideSpeech() = submit {
        val form = _uiState.value.form
        val speech = remote.saveSpeech(form, before)
        if (speech == null) before = before.withSpeechOf(form)
        speech ?: remote.saveAnswers(form, before)
            .also { if (it == null) before = before.copy(answers = form.answers) }
    }

    /** 「話し始める」。 */
    fun onFinish() {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            val problem = remote.finishSetup().problemUnless(TwinProfileFeature.SETUP_DONE)
            _uiState.update {
                it.copy(busy = false, problem = problem, finished = problem == null)
            }
        }
    }

    // できたら次へ進み、できなければ理由を出して留まる
    private fun submit(button: suspend () -> String?) {
        if (_uiState.value.busy) return
        _uiState.update { it.copy(busy = true, problem = null) }
        viewModelScope.launch {
            val problem = button()
            _uiState.update { it.copy(busy = false, problem = problem) }
            if (problem == null) move(1)
        }
    }

    private fun move(by: Int) = _uiState.update {
        val next = it.step?.let { step -> OnboardingStep.entries.getOrNull(step.ordinal + by) }
        if (it.busy || next == null) it else it.copy(step = next, problem = null)
    }

    // もう済んでいるという断りは、望みどおりなので、理由を出さない
    private fun Receipt<Unit>.problemUnless(reason: String): String? =
        problem().takeIf { this != Receipt.Rejected(reason) }
}
