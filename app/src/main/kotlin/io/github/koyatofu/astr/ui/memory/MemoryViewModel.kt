package io.github.koyatofu.astr.ui.memory

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.koyatofu.astr.arch.caller.AstrViewModel
import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.data.conversation.ConversationRepository
import io.github.koyatofu.astr.data.conversation.SessionSummary
import io.github.koyatofu.astr.data.memory.Memory
import io.github.koyatofu.astr.data.memory.MemoryRepository
import io.github.koyatofu.astr.data.settings.SettingsRepository
import io.github.koyatofu.astr.remote.UserRemote
import io.github.koyatofu.astr.ui.problem
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 記憶の画面の ViewModel。棚の中身は置き場から読み、直す、消すは UserRemote を押す。 */
@HiltViewModel
class MemoryViewModel @Inject constructor(
    remote: UserRemote,
    memories: MemoryRepository,
    private val conversations: ConversationRepository,
    settings: SettingsRepository
) : AstrViewModel<UserRemote>(remote) {
    private val _uiState = MutableStateFlow(MemoryUiState())
    val uiState: StateFlow<MemoryUiState> = _uiState.asStateFlow()
    private var reading: Job? = null

    init {
        memories.memories
            .onEach { all -> _uiState.update { it.copy(memories = all, memoriesFailed = false) } }
            .catch { _uiState.update { it.copy(memoriesFailed = true) } }
            .launchIn(viewModelScope)
        conversations.observeSessions()
            .onEach { all -> _uiState.update { it.copy(sessions = all, sessionsFailed = false) } }
            .catch { _uiState.update { it.copy(sessionsFailed = true) } }
            .launchIn(viewModelScope)
        settings.settings
            .onEach { now -> _uiState.update { it.copy(twinName = now.twin.name) } }
            // 名前が読めなければ、アプリの名前で出す
            .catch { }
            .launchIn(viewModelScope)
    }

    fun onShelf(shelf: Shelf) = _uiState.update { it.copy(shelf = shelf, problem = null) }

    // region 覚えていること

    fun onEdit(memory: Memory) = _uiState.update {
        it.copy(editing = EditingMemory(memory, memory.category, memory.text), problem = null)
    }

    fun onEditingChanged(editing: EditingMemory) = _uiState.update { it.copy(editing = editing) }

    fun onEditDismiss() = _uiState.update {
        it.copy(editing = null, confirmingDelete = false, problem = null)
    }

    fun onSave() {
        val editing = _uiState.value.editing ?: return
        run { reviseMemory(editing.memory.id, editing.category, editing.text) }
    }

    // endregion

    // region 議事録

    fun onOpenTranscript(session: SessionSummary) {
        _uiState.update { it.copy(transcript = Transcript(session), problem = null) }
        reading?.cancel()
        reading = conversations.observeMessages(session.id)
            .onEach { rows -> updateTranscript { it.copy(messages = rows) } }
            .catch { updateTranscript { it.copy(failed = true) } }
            .launchIn(viewModelScope)
    }

    fun onCloseTranscript() {
        reading?.cancel()
        _uiState.update { it.copy(transcript = null, confirmingDelete = false, problem = null) }
    }

    private fun updateTranscript(change: (Transcript) -> Transcript) =
        _uiState.update { it.copy(transcript = it.transcript?.let(change)) }

    // endregion

    // region 消す

    fun onDeleteClick() = _uiState.update { it.copy(confirmingDelete = true) }

    fun onDeleteDismiss() = _uiState.update { it.copy(confirmingDelete = false) }

    fun onDeleteConfirm() {
        val state = _uiState.value
        val memory = state.editing?.memory
        val session = state.transcript?.session
        when {
            memory != null -> run { deleteMemory(memory.id) }
            session != null -> run { deleteTranscript(session.id) }
        }
    }

    // endregion

    /** ボタンを押し、できたら窓と議事録を閉じる。断られたか失敗したら、開いたまま理由を出す。 */
    private fun run(button: suspend UserRemote.() -> Receipt<Unit>) {
        viewModelScope.launch {
            val problem = remote.button().problem()
            if (problem == null) reading?.cancel()
            _uiState.update {
                it.copy(
                    problem = problem,
                    confirmingDelete = false,
                    editing = it.editing.takeIf { problem != null },
                    transcript = it.transcript.takeIf { problem != null }
                )
            }
        }
    }
}
