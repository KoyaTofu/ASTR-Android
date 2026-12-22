package io.github.koyatofu.astr.ui.timetable

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.data.timetable.EntryKind
import io.github.koyatofu.astr.data.timetable.TimetableEntry
import io.github.koyatofu.astr.ui.theme.AstrTheme
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun TimetableRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TimetableViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    TimetableScreen(
        uiState = uiState,
        actions = TimetableActions(
            onBack = onBack,
            onEdit = viewModel::onEdit,
            onEditingChanged = viewModel::onEditingChanged,
            onEditDismiss = viewModel::onEditDismiss,
            onSave = viewModel::onSave,
            onDeleteClick = viewModel::onDeleteClick,
            onDeleteDismiss = viewModel::onDeleteDismiss,
            onDeleteConfirm = viewModel::onDeleteConfirm,
            onAddException = viewModel::onAddException,
            onRemoveException = viewModel::onRemoveException
        ),
        modifier = modifier
    )
}

/** 時間割の画面で押せるもの。 */
data class TimetableActions(
    val onBack: () -> Unit = {},
    val onEdit: (TimetableEntry?) -> Unit = {},
    val onEditingChanged: (TimetableEntry) -> Unit = {},
    val onEditDismiss: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onDeleteClick: () -> Unit = {},
    val onDeleteDismiss: () -> Unit = {},
    val onDeleteConfirm: () -> Unit = {},
    val onAddException: (LocalDate) -> Unit = {},
    val onRemoveException: (LocalDate) -> Unit = {}
)

@Composable
fun TimetableScreen(
    uiState: TimetableUiState,
    actions: TimetableActions,
    modifier: Modifier = Modifier
) {
    Scaffold(modifier = modifier.fillMaxSize(), topBar = { TopBar(actions.onBack) }) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(stringResource(R.string.timetable_note))
            if (uiState.editing == null) Problem(uiState.problem)
            Entries(uiState, actions)
            Exceptions(uiState, actions)
        }
    }
    uiState.editing?.let { EntryDialog(it, uiState.problem, actions) }
    if (uiState.confirmingDelete) DeleteDialog(actions)
}

@Composable
private fun TopBar(onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.statusBarsPadding()) {
        IconButton(onClick = onBack) {
            Icon(
                painterResource(R.drawable.ic_back),
                contentDescription = stringResource(R.string.settings_back)
            )
        }
        Text(
            stringResource(R.string.timetable_title),
            style = MaterialTheme.typography.titleLarge
        )
    }
}

@Composable
private fun Problem(reason: String?) {
    if (reason == null) return
    Text(
        stringResource(R.string.timetable_problem, reason),
        color = MaterialTheme.colorScheme.error
    )
}

// region 予定

@Composable
private fun Entries(uiState: TimetableUiState, actions: TimetableActions) {
    if (uiState.readFailed) {
        Text(
            stringResource(R.string.timetable_failed),
            color = MaterialTheme.colorScheme.error
        )
        return
    }
    val entries = uiState.entries ?: return
    if (entries.isEmpty()) Text(stringResource(R.string.timetable_empty))
    entries.forEach { entry ->
        Card(modifier = Modifier.fillMaxWidth().clickable { actions.onEdit(entry) }) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    "${stringResource(entry.kind.text())}  ${entry.days.text()}",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(entry.rangeText(), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
    OutlinedButton(onClick = { actions.onEdit(null) }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.timetable_add))
    }
}

@Composable
private fun EntryDialog(entry: TimetableEntry, problem: String?, actions: TimetableActions) {
    val change = actions.onEditingChanged
    AlertDialog(
        onDismissRequest = actions.onEditDismiss,
        title = { Text(stringResource(R.string.timetable_edit)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EntryKind.entries.forEach { kind ->
                        FilterChip(
                            selected = entry.kind == kind,
                            onClick = { change(entry.copy(kind = kind)) },
                            label = { Text(stringResource(kind.text())) }
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DayOfWeek.entries.forEach { day ->
                        val selected = day in entry.days
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val days = if (selected) entry.days - day else entry.days + day
                                change(entry.copy(days = days))
                            },
                            label = { Text(day.text()) }
                        )
                    }
                }
                TimeButton(R.string.timetable_start, entry.start) { change(entry.copy(start = it)) }
                TimeButton(R.string.timetable_end, entry.end) { change(entry.copy(end = it)) }
                Problem(problem)
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onSave) { Text(stringResource(R.string.timetable_save)) }
        },
        dismissButton = {
            if (entry.id != null) {
                TextButton(onClick = actions.onDeleteClick) {
                    Text(stringResource(R.string.timetable_delete))
                }
            }
            TextButton(onClick = actions.onEditDismiss) {
                Text(stringResource(R.string.timetable_cancel))
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeButton(text: Int, time: LocalTime, onPick: (LocalTime) -> Unit) {
    var open by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(text, TIME.format(time)))
    }
    if (!open) return
    val picker = rememberTimePickerState(time.hour, time.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = { open = false },
        text = { TimePicker(picker) },
        confirmButton = {
            TextButton(
                onClick = {
                    open = false
                    onPick(LocalTime.of(picker.hour, picker.minute))
                }
            ) { Text(stringResource(R.string.timetable_ok)) }
        },
        dismissButton = {
            TextButton(onClick = { open = false }) {
                Text(stringResource(R.string.timetable_cancel))
            }
        }
    )
}

@Composable
private fun DeleteDialog(actions: TimetableActions) = AlertDialog(
    onDismissRequest = actions.onDeleteDismiss,
    title = { Text(stringResource(R.string.timetable_delete_title)) },
    confirmButton = {
        TextButton(onClick = actions.onDeleteConfirm) {
            Text(stringResource(R.string.timetable_delete))
        }
    },
    dismissButton = {
        TextButton(onClick = actions.onDeleteDismiss) {
            Text(stringResource(R.string.timetable_cancel))
        }
    }
)

// endregion

// region 休みの日

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Exceptions(uiState: TimetableUiState, actions: TimetableActions) {
    var open by remember { mutableStateOf(false) }
    Text(
        stringResource(R.string.timetable_exceptions),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 16.dp)
    )
    Text(stringResource(R.string.timetable_exceptions_note))
    uiState.exceptions.forEach { date ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${DATE.format(date)}（${date.dayOfWeek.text()}）",
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { actions.onRemoveException(date) }) {
                Text(stringResource(R.string.timetable_exception_remove))
            }
        }
    }
    OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.timetable_exception_add))
    }
    if (!open) return
    // 日付を選ぶ部品は、日付を UTC の 0 時のミリ秒で受け渡す
    val picker = rememberDatePickerState(
        initialSelectedDateMillis =
            uiState.today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    )
    DatePickerDialog(
        onDismissRequest = { open = false },
        confirmButton = {
            TextButton(
                onClick = {
                    open = false
                    picker.selectedDateMillis?.let {
                        actions.onAddException(
                            Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()
                        )
                    }
                }
            ) { Text(stringResource(R.string.timetable_ok)) }
        },
        dismissButton = {
            TextButton(onClick = { open = false }) {
                Text(stringResource(R.string.timetable_cancel))
            }
        }
    ) { DatePicker(picker) }
}

// endregion

private val TIME = DateTimeFormatter.ofPattern("H:mm")
private val DATE = DateTimeFormatter.ofPattern("M/d")

private fun DayOfWeek.text(): String = getDisplayName(TextStyle.NARROW, Locale.JAPANESE)

private fun Set<DayOfWeek>.text(): String = sorted().joinToString("") { it.text() }

private fun EntryKind.text(): Int = when (this) {
    EntryKind.QUIET -> R.string.timetable_quiet
    EntryKind.SLEEP -> R.string.timetable_sleep
}

@Composable
private fun TimetableEntry.rangeText(): String = stringResource(
    if (end <= start) R.string.timetable_range_next_day else R.string.timetable_range,
    TIME.format(start),
    TIME.format(end)
)

@Preview
@Composable
private fun TimetableScreenPreview() {
    AstrTheme {
        TimetableScreen(
            uiState = TimetableUiState(
                entries = listOf(NEW_ENTRY.copy(id = 1, days = DayOfWeek.entries.take(5).toSet())),
                exceptions = listOf(LocalDate.ofEpochDay(0))
            ),
            actions = TimetableActions()
        )
    }
}
