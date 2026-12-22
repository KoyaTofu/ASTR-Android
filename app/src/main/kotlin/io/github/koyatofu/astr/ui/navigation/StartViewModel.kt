package io.github.koyatofu.astr.ui.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.koyatofu.astr.data.settings.SettingsRepository
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** アプリを開いたときに、最初に出す画面を決める。読むだけで、リモコンは押さない。 */
@HiltViewModel
class StartViewModel @Inject constructor(settings: SettingsRepository) : ViewModel() {
    private val _needsSetup = MutableStateFlow<Boolean?>(null)

    /** はじめての設定を出すか。設定を読めるまでは null で、何も出さない。開いた後は変えない。 */
    val needsSetup: StateFlow<Boolean?> = _needsSetup.asStateFlow()

    init {
        viewModelScope.launch {
            _needsSetup.value = settings.settings.first().setup.doneAt == null
        }
    }
}
