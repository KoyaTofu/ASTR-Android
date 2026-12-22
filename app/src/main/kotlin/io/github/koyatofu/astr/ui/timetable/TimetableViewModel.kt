package io.github.koyatofu.astr.ui.timetable

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.koyatofu.astr.arch.caller.AstrViewModel
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.core.time.TimetableCalculator
import io.github.koyatofu.astr.data.timetable.TimetableEntry
import io.github.koyatofu.astr.data.timetable.TimetableRepository
import io.github.koyatofu.astr.remote.UserRemote
import java.time.LocalDate
import javax.inject.Inject
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 時間割の画面の ViewModel。時間割は置き場から読み、変えるときは UserRemote を押す。 */
@HiltViewModel
class TimetableViewModel @Inject constructor(
    remote: UserRemote,
    timetables: TimetableRepository,
    calculator: TimetableCalculator,
    clock: Clock
) : AstrViewModel<UserRemote>(remote) {
    private val today = calculator.dateOf(clock.now())
    private val _uiState = MutableStateFlow(TimetableUiState(today = today))
    val uiState: StateFlow<TimetableUiState> = _uiState.asStateFlow()

    init {
        timetables.timetable
            .onEach { timetable ->
                _uiState.update { state ->
                    state.copy(
                        entries = timetable.entries,
                        // 昨日の分は、日をまたいで続いている予定を休みにしたときに要る
                        exceptions = timetable.exceptions.filter {
                            it >= today.minusDays(1)
                        }.sorted(),
                        readFailed = false
                    )
                }
            }
            .catch { _uiState.update { it.copy(readFailed = true) } }
            .launchIn(viewModelScope)
    }

    /** [entry] が null なら、新しい予定。 */
    fun onEdit(entry: TimetableEntry?) =
        _uiState.update { it.copy(editing = entry ?: NEW_ENTRY, problem = null) }

    fun onEditingChanged(entry: TimetableEntry) = _uiState.update { it.copy(editing = entry) }

    fun onEditDismiss() = _uiState.update {
        it.copy(editing = null, confirmingDelete = false, problem = null)
    }

    fun onSave() {
        val entry = _uiState.value.editing ?: return
        run(closes = true) { saveTimetableEntry(entry) }
    }

    fun onDeleteClick() = _uiState.update { it.copy(confirmingDelete = true) }

    fun onDeleteDismiss() = _uiState.update { it.copy(confirmingDelete = false) }

    fun onDeleteConfirm() {
        val id = _uiState.value.editing?.id ?: return
        run(closes = true) { deleteTimetableEntry(id) }
    }

    fun onAddException(date: LocalDate) = run { addTimetableException(date) }

    fun onRemoveException(date: LocalDate) = run { removeTimetableException(date) }

    /** ボタンを押し、断られたか失敗したら理由を出す。[closes] なら、できたときに窓を閉じる。 */
    private fun run(closes: Boolean = false, button: suspend UserRemote.() -> Receipt<Unit>) {
        viewModelScope.launch {
            val problem = when (val receipt = remote.button()) {
                is Receipt.Done -> null
                is Receipt.Rejected -> receipt.reason
                is Receipt.NeedsConfirmation -> receipt.reason
                is Receipt.Failed -> "保存できない"
            }
            _uiState.update {
                it.copy(
                    problem = problem,
                    confirmingDelete = false,
                    editing = if (closes && problem == null) null else it.editing
                )
            }
        }
    }
}
