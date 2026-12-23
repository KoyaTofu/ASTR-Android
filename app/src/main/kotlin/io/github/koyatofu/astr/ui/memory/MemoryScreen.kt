package io.github.koyatofu.astr.ui.memory

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.data.conversation.SessionSummary
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.data.memory.Memory
import io.github.koyatofu.astr.data.memory.MemoryCategory
import io.github.koyatofu.astr.ui.theme.AstrColors
import io.github.koyatofu.astr.ui.theme.AstrTheme
import io.github.koyatofu.astr.ui.withLinks
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.time.Instant
import kotlin.time.toJavaInstant

@Composable
fun MemoryRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MemoryViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    MemoryScreen(
        uiState = uiState,
        actions = MemoryActions(
            onBack = onBack,
            onShelf = viewModel::onShelf,
            onEdit = viewModel::onEdit,
            onEditingChanged = viewModel::onEditingChanged,
            onEditDismiss = viewModel::onEditDismiss,
            onSave = viewModel::onSave,
            onOpenTranscript = viewModel::onOpenTranscript,
            onCloseTranscript = viewModel::onCloseTranscript,
            onDeleteClick = viewModel::onDeleteClick,
            onDeleteDismiss = viewModel::onDeleteDismiss,
            onDeleteConfirm = viewModel::onDeleteConfirm
        ),
        modifier = modifier
    )
}

/** 記憶の画面で押せるもの。 */
data class MemoryActions(
    val onBack: () -> Unit = {},
    val onShelf: (Shelf) -> Unit = {},
    val onEdit: (Memory) -> Unit = {},
    val onEditingChanged: (EditingMemory) -> Unit = {},
    val onEditDismiss: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onOpenTranscript: (SessionSummary) -> Unit = {},
    val onCloseTranscript: () -> Unit = {},
    val onDeleteClick: () -> Unit = {},
    val onDeleteDismiss: () -> Unit = {},
    val onDeleteConfirm: () -> Unit = {}
)

@Composable
fun MemoryScreen(uiState: MemoryUiState, actions: MemoryActions, modifier: Modifier = Modifier) {
    val transcript = uiState.transcript
    BackHandler(enabled = transcript != null, onBack = actions.onCloseTranscript)
    Scaffold(modifier = modifier.fillMaxSize(), topBar = { TopBar(transcript, actions) }) { inner ->
        Column(modifier = Modifier.fillMaxSize().padding(inner)) {
            if (transcript == null) {
                Shelves(uiState, actions)
            } else {
                Problem(uiState.problem)
                TranscriptRows(transcript, uiState.twinName)
            }
        }
    }
    uiState.editing?.let { EditDialog(it, uiState.problem, actions) }
    if (uiState.confirmingDelete) DeleteDialog(isMemory = uiState.editing != null, actions)
}

@Composable
private fun TopBar(transcript: Transcript?, actions: MemoryActions) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().statusBarsPadding()
    ) {
        IconButton(
            onClick = if (transcript ==
                null
            ) {
                actions.onBack
            } else {
                actions.onCloseTranscript
            }
        ) {
            Icon(
                painterResource(R.drawable.ic_back),
                contentDescription = stringResource(R.string.settings_back)
            )
        }
        Text(
            transcript?.session?.sessionDate?.text() ?: stringResource(R.string.memory_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f)
        )
        if (transcript != null) {
            TextButton(onClick = actions.onDeleteClick) {
                Text(stringResource(R.string.memory_delete))
            }
        }
    }
}

@Composable
private fun Problem(reason: String?) {
    if (reason == null) return
    Text(
        reason,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(16.dp)
    )
}

// region 棚

@Composable
private fun Shelves(uiState: MemoryUiState, actions: MemoryActions) {
    PrimaryTabRow(selectedTabIndex = uiState.shelf.ordinal) {
        Shelf.entries.forEach { shelf ->
            Tab(
                selected = shelf == uiState.shelf,
                onClick = { actions.onShelf(shelf) },
                text = { Text(stringResource(shelf.text())) }
            )
        }
    }
    when (uiState.shelf) {
        Shelf.ABOUT_YOU -> Memories(uiState.memories, uiState.memoriesFailed, actions.onEdit)

        Shelf.DIARY -> Note(R.string.memory_diary_later)

        Shelf.TRANSCRIPTS ->
            Sessions(uiState.sessions, uiState.sessionsFailed, actions.onOpenTranscript)
    }
}

@Composable
private fun Note(text: Int) = Text(stringResource(text), modifier = Modifier.padding(16.dp))

@Composable
private fun Memories(memories: List<Memory>?, failed: Boolean, onEdit: (Memory) -> Unit) {
    if (failed) return Note(R.string.memory_failed)
    if (memories == null) return
    if (memories.isEmpty()) return Note(R.string.memory_empty)
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        MemoryCategory.entries.forEach { category ->
            val rows = memories.filter { it.category == category }
            if (rows.isEmpty()) return@forEach
            item(key = category.name) {
                Text(
                    stringResource(category.text()),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            items(rows, key = { it.id }) { MemoryCard(it, onEdit) }
        }
    }
}

@Composable
private fun MemoryCard(memory: Memory, onEdit: (Memory) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().clickable { onEdit(memory) }) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(memory.text)
            memory.previousText?.let {
                Text(
                    stringResource(R.string.memory_previous, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = AstrColors.Muted
                )
            }
            Text(
                stringResource(R.string.memory_learned, memory.learnedAt.toDate().text()),
                style = MaterialTheme.typography.bodySmall,
                color = AstrColors.Muted
            )
        }
    }
}

@Composable
private fun Sessions(
    sessions: List<SessionSummary>?,
    failed: Boolean,
    onOpen: (SessionSummary) -> Unit
) {
    if (failed) return Note(R.string.memory_failed)
    if (sessions == null) return
    if (sessions.isEmpty()) return Note(R.string.memory_no_transcripts)
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(sessions, key = { it.id }) { session ->
            Card(modifier = Modifier.fillMaxWidth().clickable { onOpen(session) }) {
                Row(modifier = Modifier.padding(16.dp)) {
                    Text(session.sessionDate.text(), modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.memory_utterances, session.utterances))
                }
            }
        }
    }
}

// endregion

@Composable
private fun TranscriptRows(transcript: Transcript, twinName: String?) {
    if (transcript.failed) return Note(R.string.memory_failed)
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(transcript.messages.orEmpty(), key = { it.id }) { message ->
            val who = if (message.speaker == Speaker.USER) {
                stringResource(R.string.memory_you)
            } else {
                twinName ?: stringResource(R.string.app_name)
            }
            Column {
                Text(
                    "$who  ${message.createdAt.toClock()}",
                    style = MaterialTheme.typography.labelMedium,
                    color = AstrColors.Muted
                )
                Text(withLinks(message.text))
            }
        }
    }
}

// region 窓

@Composable
private fun EditDialog(editing: EditingMemory, problem: String?, actions: MemoryActions) {
    val change = actions.onEditingChanged
    val readable = editing.memory.readable
    AlertDialog(
        onDismissRequest = actions.onEditDismiss,
        title = { Text(stringResource(R.string.memory_edit)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                if (readable) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MemoryCategory.entries.forEach { category ->
                            FilterChip(
                                selected = editing.category == category,
                                onClick = { change(editing.copy(category = category)) },
                                label = { Text(stringResource(category.text())) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = editing.text,
                        onValueChange = { change(editing.copy(text = it)) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    Text(stringResource(R.string.memory_unreadable))
                }
                if (problem != null) {
                    Text(
                        problem,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            if (readable) {
                TextButton(onClick = actions.onSave) {
                    Text(stringResource(R.string.memory_save))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDeleteClick) {
                Text(stringResource(R.string.memory_delete))
            }
            TextButton(onClick = actions.onEditDismiss) {
                Text(stringResource(R.string.memory_cancel))
            }
        }
    )
}

@Composable
private fun DeleteDialog(isMemory: Boolean, actions: MemoryActions) = AlertDialog(
    onDismissRequest = actions.onDeleteDismiss,
    title = {
        Text(
            stringResource(
                if (isMemory) {
                    R.string.memory_delete_title
                } else {
                    R.string.memory_delete_transcript_title
                }
            )
        )
    },
    text = {
        Text(
            stringResource(
                if (isMemory) {
                    R.string.memory_delete_note
                } else {
                    R.string.memory_delete_transcript_note
                }
            )
        )
    },
    confirmButton = {
        TextButton(onClick = actions.onDeleteConfirm) {
            Text(stringResource(R.string.memory_delete))
        }
    },
    dismissButton = {
        TextButton(onClick = actions.onDeleteDismiss) {
            Text(stringResource(R.string.memory_cancel))
        }
    }
)

// endregion

private val DATE = DateTimeFormatter.ofPattern("yyyy/M/d(E)", Locale.JAPANESE)
private val CLOCK = DateTimeFormatter.ofPattern("H:mm")

private fun LocalDate.text(): String = DATE.format(this)

private fun Instant.toDate(): LocalDate =
    toJavaInstant().atZone(ZoneId.systemDefault()).toLocalDate()

private fun Instant.toClock(): String = CLOCK.format(toJavaInstant().atZone(ZoneId.systemDefault()))

private fun Shelf.text(): Int = when (this) {
    Shelf.ABOUT_YOU -> R.string.memory_shelf_about_you
    Shelf.DIARY -> R.string.memory_shelf_diary
    Shelf.TRANSCRIPTS -> R.string.memory_shelf_transcripts
}

private fun MemoryCategory.text(): Int = when (this) {
    MemoryCategory.BASIC -> R.string.memory_basic
    MemoryCategory.PREFERENCE -> R.string.memory_preference
    MemoryCategory.STYLE -> R.string.memory_style
    MemoryCategory.RELATION -> R.string.memory_relation
    MemoryCategory.GOAL -> R.string.memory_goal
    MemoryCategory.RHYTHM -> R.string.memory_rhythm
    MemoryCategory.OTHER -> R.string.memory_other
}

@Preview
@Composable
private fun MemoryScreenPreview() {
    val learnedAt = Instant.fromEpochSeconds(0)
    AstrTheme {
        MemoryScreen(
            uiState = MemoryUiState(
                memories = listOf(
                    Memory(1, MemoryCategory.BASIC, "猫を飼っている", null, true, learnedAt),
                    Memory(2, MemoryCategory.PREFERENCE, "紅茶が好き", "緑茶が好き", true, learnedAt)
                )
            ),
            actions = MemoryActions()
        )
    }
}
