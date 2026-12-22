package io.github.koyatofu.astr.ui.twin

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.caller.AstrViewModel
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.remote.UserRemote
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 双子の画面の状態。[form] が null なら、まだ読めていない。 */
data class TwinUiState(
    val form: TwinForm? = null,
    /** 性格の土台の文。 */
    val personality: String? = null,
    /** 質問に答えたが、性格の土台がまだない。 */
    val thinking: Boolean = false,
    val saving: Boolean = false,
    val saved: Boolean = false,
    val problems: List<String> = emptyList()
)

/** 双子の画面の ViewModel。保存されている値は設定の流れから読み、変えるときは UserRemote を押す。 */
@HiltViewModel
class TwinViewModel @Inject constructor(
    remote: UserRemote,
    settings: SettingsRepository,
    @param:ApplicationScope private val appScope: CoroutineScope
) : AstrViewModel<UserRemote>(remote) {
    private val _uiState = MutableStateFlow(TwinUiState())
    val uiState: StateFlow<TwinUiState> = _uiState.asStateFlow()

    // 欄を出したときか、最後に保存したときの値。これと違うものだけを保存する
    private var before = TwinForm()

    init {
        settings.settings.map { it.twin }
            .onEach { twin ->
                if (_uiState.value.form == null) before = TwinForm.of(twin)
                _uiState.update {
                    it.copy(
                        form = it.form ?: before,
                        personality = twin.personality,
                        thinking = twin.personality == null && !twin.answers.isEmpty
                    )
                }
            }
            .launchIn(viewModelScope)
    }

    fun onChange(change: (TwinForm) -> TwinForm) = _uiState.update { ui ->
        val form = ui.form?.let(change)
        // 欄は、出したときにも今の値を知らせてくる
        if (form == ui.form) ui else ui.copy(form = form, saved = false)
    }

    fun onSave() {
        val form = _uiState.value.form ?: return
        if (_uiState.value.saving) return
        _uiState.update { it.copy(saving = true, saved = false, problems = emptyList()) }
        // 画面を閉じても、途中で止めない
        appScope.launch {
            val symbol = remote.saveSymbol(form, before)
            if (symbol == null) before = before.withSymbolOf(form)
            val speech = remote.saveSpeech(form, before)
            if (speech == null) before = before.withSpeechOf(form)
            val answers = remote.saveAnswers(form, before)
            if (answers == null) before = before.copy(answers = form.answers)
            val problems = listOfNotNull(symbol, speech, answers).distinct()
            _uiState.update {
                // 保存を待つ間に書き足していたら、まだ保存できていない
                val saved = problems.isEmpty() && it.form == form
                it.copy(saving = false, saved = saved, problems = problems)
            }
        }
    }
}
