package io.github.koyatofu.astr.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.core.usage.MonthlyUsage
import io.github.koyatofu.astr.ui.theme.AstrTheme
import java.time.YearMonth

@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onOpenTimetable: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenTwin: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 画面を閉じたときも、アプリが裏に回ったときも、ここを通る
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.commitNumbers() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onStart() }
    ClipboardCleaner(uiState.clipboardClearRequested, viewModel::onClipboardCleared)
    SettingsScreen(
        uiState = uiState,
        actions = SettingsActions(
            onBack = onBack,
            onOpenTimetable = onOpenTimetable,
            onOpenMemory = onOpenMemory,
            onOpenTwin = onOpenTwin,
            onApiKeyInput = viewModel::onApiKeyInput,
            onToggleApiKeyVisible = viewModel::onToggleApiKeyVisible,
            onSaveApiKey = viewModel::onSaveApiKey,
            onClearApiKeyClick = viewModel::onClearApiKeyClick,
            onClearApiKeyDismiss = viewModel::onClearApiKeyDismiss,
            onClearApiKeyConfirm = viewModel::onClearApiKeyConfirm,
            onVoiceOutside = viewModel::onVoiceOutside,
            onBudgetInput = viewModel::onBudgetInput,
            onRateInput = viewModel::onRateInput,
            onCommitNumbers = { viewModel.commitNumbers() }
        ),
        modifier = modifier
    )
}

/** 設定の画面で押せるもの。 */
data class SettingsActions(
    val onBack: () -> Unit = {},
    val onOpenTimetable: () -> Unit = {},
    val onOpenMemory: () -> Unit = {},
    val onOpenTwin: () -> Unit = {},
    val onApiKeyInput: (String) -> Unit = {},
    val onToggleApiKeyVisible: () -> Unit = {},
    val onSaveApiKey: () -> Unit = {},
    val onClearApiKeyClick: () -> Unit = {},
    val onClearApiKeyDismiss: () -> Unit = {},
    val onClearApiKeyConfirm: () -> Unit = {},
    val onVoiceOutside: (Boolean) -> Unit = {},
    val onBudgetInput: (String) -> Unit = {},
    val onRateInput: (String) -> Unit = {},
    val onCommitNumbers: () -> Unit = {}
)

@Composable
fun SettingsScreen(
    uiState: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier
) {
    Scaffold(modifier = modifier.fillMaxSize(), topBar = {
        SettingsTopBar(actions.onBack)
    }) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (uiState.saveFailed) {
                Text(
                    stringResource(R.string.settings_save_failed),
                    color = MaterialTheme.colorScheme.error
                )
            }
            OutlinedButton(onClick = actions.onOpenTwin, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.twin_title))
            }
            OutlinedButton(onClick = actions.onOpenMemory, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.memory_title))
            }
            OutlinedButton(onClick = actions.onOpenTimetable, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.timetable_title))
            }
            if (uiState.loaded) {
                ApiKeySection(uiState, actions)
                VoiceSection(uiState.voiceOutside, !uiState.checking, actions.onVoiceOutside)
                UsageSection(uiState)
                NumbersSection(uiState, actions)
            }
        }
    }
    if (uiState.confirmingClear) {
        AlertDialog(
            onDismissRequest = actions.onClearApiKeyDismiss,
            title = { Text(stringResource(R.string.settings_clear_title)) },
            text = { Text(stringResource(R.string.settings_clear_text)) },
            confirmButton = {
                TextButton(onClick = actions.onClearApiKeyConfirm) {
                    Text(stringResource(R.string.settings_clear_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = actions.onClearApiKeyDismiss) {
                    Text(stringResource(R.string.settings_clear_cancel))
                }
            }
        )
    }
}

@Composable
private fun SettingsTopBar(onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // ステータスバーの下に置く。Scaffold の topBar は自分では避けない
            .statusBarsPadding()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(
                painterResource(R.drawable.ic_back),
                contentDescription = stringResource(R.string.settings_back)
            )
        }
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun VoiceSection(outside: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    SectionCard(stringResource(R.string.settings_voice)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_voice_outside), modifier = Modifier.weight(1f))
            Switch(checked = outside, onCheckedChange = onChange, enabled = enabled)
        }
        Text(
            stringResource(R.string.settings_voice_note),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun UsageSection(uiState: SettingsUiState) {
    SectionCard(stringResource(R.string.settings_usage)) {
        val usage = uiState.usage
        if (usage != null) {
            Text(
                stringResource(R.string.settings_usage_amount, usage.yen.toInt(), usage.calls),
                style = MaterialTheme.typography.headlineMedium
            )
            val percent = uiState.usagePercent
            LinearProgressIndicator(
                progress = { percent.coerceAtMost(FULL) / FULL.toFloat() },
                modifier = Modifier.fillMaxWidth()
            )
            Text(stringResource(R.string.settings_usage_percent, usage.budgetYen, percent))
            if (percent >= NOTICE_PERCENT) {
                Text(
                    stringResource(R.string.settings_usage_over80),
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
        Text(
            stringResource(R.string.settings_usage_note),
            style = MaterialTheme.typography.bodySmall
        )
        Links(listOf(R.string.settings_link_billing to BILLING_URL))
    }
}

@Composable
private fun NumbersSection(uiState: SettingsUiState, actions: SettingsActions) {
    SectionCard(stringResource(R.string.settings_budget_section)) {
        NumberRow(
            label = stringResource(R.string.settings_budget),
            value = uiState.budgetInput,
            onValueChange = actions.onBudgetInput,
            onCommit = actions.onCommitNumbers,
            enabled = !uiState.checking,
            error = (NumberField.BUDGET in uiState.rejectedFields)
                .takeIf { it }?.let { stringResource(R.string.settings_budget_range) }
        )
        NumberRow(
            label = stringResource(R.string.settings_rate),
            value = uiState.rateInput,
            onValueChange = actions.onRateInput,
            onCommit = actions.onCommitNumbers,
            enabled = !uiState.checking,
            error = (NumberField.RATE in uiState.rejectedFields)
                .takeIf { it }?.let { stringResource(R.string.settings_rate_range) }
        )
        Text(
            stringResource(R.string.settings_budget_note),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun NumberRow(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onCommit: () -> Unit,
    enabled: Boolean,
    error: String?
) {
    val focusManager = LocalFocusManager.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier
                .width(120.dp)
                // 欄から離れたら保存する
                .onFocusChanged { if (!it.isFocused) onCommit() },
            enabled = enabled,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.End),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done
            ),
            keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() })
        )
        Text(stringResource(R.string.settings_yen), modifier = Modifier.padding(start = 8.dp))
    }
    if (error != null) Text(error, color = MaterialTheme.colorScheme.error)
}

private const val FULL = 100
private const val NOTICE_PERCENT = 80
private const val BILLING_URL = "https://console.anthropic.com/settings/billing"

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    AstrTheme {
        SettingsScreen(
            uiState = SettingsUiState(
                loaded = true,
                apiKeyTail = "Q7xk",
                budgetInput = "500",
                rateInput = "150",
                usage = MonthlyUsage(YearMonth.of(2026, 12), 148, 2_080_000, 312, 500)
            ),
            actions = SettingsActions()
        )
    }
}
