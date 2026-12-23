package io.github.koyatofu.astr.ui.settings

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.koyatofu.astr.ApplicationScope
import io.github.koyatofu.astr.arch.caller.AstrViewModel
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.ai.ApiKey
import io.github.koyatofu.astr.core.usage.UsageMeter
import io.github.koyatofu.astr.data.settings.VoiceOutside
import io.github.koyatofu.astr.feature.profile.ApiKeyStatus
import io.github.koyatofu.astr.feature.profile.ApiKeyUnusableException
import io.github.koyatofu.astr.feature.profile.SavedKeyFeature
import io.github.koyatofu.astr.feature.profile.SavedKeyState
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.feature.profile.TwinProfileState
import io.github.koyatofu.astr.remote.UserRemote
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/**
 * 設定の画面の ViewModel。
 *
 * 保存されている値は TwinProfileFeature の状態から、今月の使用量は UsageMeter から読む。
 * 変えるときは UserRemote を押す。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
    remote: UserRemote,
    private val profile: TwinProfileFeature,
    savedKey: SavedKeyFeature,
    private val usageMeter: UsageMeter,
    @param:ApplicationScope private val appScope: CoroutineScope
) : AstrViewModel<UserRemote>(remote) {
    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    // 保存されている値。範囲の外の値を入れたときに、欄をこれに戻す
    private var saved = TwinProfileState()

    // 保存を押してから受付票が届くまで。機能が確かめ始める前と後の、短い間も触れなくする
    private var savingApiKey = false

    // 今月。画面に戻るたびに確かめ直し、月が変わっていたら数え直す
    private val month = MutableStateFlow(usageMeter.currentMonth())

    init {
        combine(profile.changes, savedKey.changes) { now, key -> now.state to key.state }
            .onEach { (now, key) -> applyProfile(now, key) }
            .launchIn(viewModelScope)
        month.flatMapLatest(usageMeter::observeMonth)
            .onEach { usage -> _uiState.update { it.copy(usage = usage) } }
            .launchIn(viewModelScope)
        press({ loadProfile() }) { receipt ->
            if (receipt !is Receipt.Done) _uiState.update { it.copy(saveFailed = true) }
        }
    }

    // 機能の状態を画面に写す。数の欄は、読み終えた最初の 1 回と、保存した後だけ書き換える
    private fun applyProfile(profile: TwinProfileState, key: SavedKeyState) {
        // 前のキーの結果を、入れ直したキーの結果として出さない
        val sameKey = profile.apiKeyTail != null && key.tail == profile.apiKeyTail
        _uiState.update { ui ->
            val fill = profile.loaded && !ui.loaded
            ui.copy(
                loaded = profile.loaded,
                apiKeyTail = profile.apiKeyTail,
                apiKeyStatus = if (sameKey && profile.apiKeyCheck == ApiKeyStatus.NotChecked) {
                    key.status
                } else {
                    profile.apiKeyCheck
                },
                checkingSavedKey = sameKey && key.checking,
                voiceOutside = profile.voiceOutside == VoiceOutside.ALLOWED,
                checking = savingApiKey || profile.checkingApiKey,
                budgetInput = if (fill) profile.monthlyBudgetYen.toString() else ui.budgetInput,
                rateInput = if (fill) profile.usdJpyRate.toString() else ui.rateInput
            )
        }
        saved = profile
    }

    fun onVoiceOutside(allowed: Boolean) = press({ setVoiceOutside(allowed) }) { receipt ->
        if (receipt !is Receipt.Done) _uiState.update { it.copy(saveFailed = true) }
    }

    /** 画面が見えるようになるたびに呼ぶ。開いたまま月が変わったときに数え直す。 */
    fun onStart() {
        month.value = usageMeter.currentMonth()
    }

    fun onApiKeyInput(text: String) = _uiState.update {
        it.copy(apiKeyInput = text)
    }

    fun onToggleApiKeyVisible() = _uiState.update { it.copy(apiKeyVisible = !it.apiKeyVisible) }

    fun onSaveApiKey() {
        val current = _uiState.value
        if (current.checking || current.apiKeyInput.isBlank()) return
        _uiState.update { it.copy(saveFailed = false) }
        // 確かめている間は数の保存が断られるので、打ちかけの数を先に保存する
        val numbers = commitNumbers()
        savingApiKey = true
        _uiState.update { it.copy(checking = true) }
        press({
            numbers.joinAll()
            saveApiKey(ApiKey(current.apiKeyInput))
        }) { receipt ->
            savingApiKey = false
            _uiState.update { ui ->
                // 画面の状態は機能の状態より遅れて届くことがあるので、機能の状態を直接見る
                val stored =
                    receipt is Receipt.Done && profile.state.apiKeyCheck == ApiKeyStatus.Usable
                ui.copy(
                    checking = false,
                    // 使えない理由は apiKeyStatus で出す。ここで出すのは、保存そのものができなかったときだけ
                    saveFailed = ui.saveFailed || (
                        receipt !is Receipt.Done &&
                            (receipt as? Receipt.Failed)?.cause !is ApiKeyUnusableException
                        ),
                    apiKeyInput = if (stored) "" else ui.apiKeyInput,
                    apiKeyVisible = if (stored) false else ui.apiKeyVisible,
                    clipboardClearRequested = stored
                )
            }
        }
    }

    /** 画面がクリップボードを空にしたら呼ぶ。 */
    fun onClipboardCleared() = _uiState.update {
        it.copy(clipboardClearRequested = false)
    }

    fun onClearApiKeyClick() = _uiState.update { it.copy(confirmingClear = true) }

    fun onClearApiKeyDismiss() = _uiState.update { it.copy(confirmingClear = false) }

    fun onClearApiKeyConfirm() {
        _uiState.update { it.copy(confirmingClear = false) }
        press({ clearApiKey() }) { receipt ->
            if (receipt !is Receipt.Done) _uiState.update { it.copy(saveFailed = true) }
        }
    }

    fun onBudgetInput(text: String) = _uiState.update {
        it.copy(
            budgetInput = text.filter(Char::isDigit),
            rejectedFields = it.rejectedFields - NumberField.BUDGET
        )
    }

    fun onRateInput(text: String) = _uiState.update {
        it.copy(
            rateInput = text.filter(Char::isDigit),
            rejectedFields = it.rejectedFields - NumberField.RATE
        )
    }

    /**
     * 目安額とドル円レートの欄を保存する。欄から離れたとき、画面を閉じるとき、アプリが裏に回ったときに呼ぶ。
     *
     * 画面を閉じても保存が途中で止まらないよう、アプリ全体の Scope で押す。
     * 範囲の外の値は保存せず、欄を前の値に戻す。保存を待てるように、始めた仕事を返す。
     */
    fun commitNumbers(): List<Job> {
        val ui = _uiState.value
        if (!ui.loaded || ui.checking) return emptyList()
        val jobs = mutableListOf<Job>()
        val budget = ui.budgetInput.toIntOrNull()
        val rate = ui.rateInput.toIntOrNull()
        when {
            budget == null || budget !in 1..TwinProfileFeature.MAX_BUDGET_YEN ->
                reject(NumberField.BUDGET)

            budget != saved.monthlyBudgetYen ->
                jobs += save(NumberField.BUDGET) { setMonthlyBudget(budget) }
        }
        when {
            rate == null || rate !in 1..TwinProfileFeature.MAX_USD_JPY_RATE ->
                reject(NumberField.RATE)

            rate != saved.usdJpyRate ->
                jobs += save(NumberField.RATE) { setUsdJpyRate(rate) }
        }
        return jobs
    }

    // 保存できなかったら、欄を保存されている値に戻す
    private fun save(field: NumberField, button: suspend UserRemote.() -> Receipt<Unit>): Job =
        appScope.launch {
            val receipt = remote.button()
            if (receipt !is Receipt.Done) {
                _uiState.update { revert(it, field).copy(saveFailed = true) }
            }
        }

    private fun revert(ui: SettingsUiState, field: NumberField) = when (field) {
        NumberField.BUDGET -> ui.copy(budgetInput = saved.monthlyBudgetYen.toString())
        NumberField.RATE -> ui.copy(rateInput = saved.usdJpyRate.toString())
    }

    private fun reject(field: NumberField) = _uiState.update {
        revert(it, field).copy(rejectedFields = it.rejectedFields + field)
    }
}
