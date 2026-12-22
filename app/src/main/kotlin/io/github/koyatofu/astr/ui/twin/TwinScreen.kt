package io.github.koyatofu.astr.ui.twin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import io.github.koyatofu.astr.ui.theme.AstrTheme

@Composable
fun TwinRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TwinViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    TwinScreen(uiState, onBack, viewModel::onChange, viewModel::onSave, modifier)
}

@Composable
internal fun TwinScreen(
    uiState: TwinUiState,
    onBack: () -> Unit,
    onChange: ChangeForm,
    onSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.safeDrawingPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        painterResource(R.drawable.ic_back),
                        contentDescription = stringResource(R.string.settings_back)
                    )
                }
                Text(
                    stringResource(R.string.twin_title),
                    style = MaterialTheme.typography.titleLarge
                )
            }
            uiState.form?.let { form ->
                Column(
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp)
                ) {
                    SymbolFields(form, onChange)
                    SpeechFields(form, onChange)
                    QuestionFields(form.answers, onChange)
                    Personality(uiState)
                }
                SaveBar(uiState, onSave)
            }
        }
    }
}

@Composable
private fun Personality(uiState: TwinUiState) {
    val text = uiState.personality
        ?: if (uiState.thinking) stringResource(R.string.twin_personality_waiting) else return
    Column {
        Text(
            stringResource(R.string.twin_personality),
            style = MaterialTheme.typography.titleSmall
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun SaveBar(uiState: TwinUiState, onSave: () -> Unit) {
    Column(modifier = Modifier.padding(16.dp)) {
        uiState.problems.forEach {
            Text(stringResource(R.string.problem, it), color = MaterialTheme.colorScheme.error)
        }
        if (uiState.saved) {
            Text(
                stringResource(R.string.twin_saved),
                color = MaterialTheme.colorScheme.primary
            )
        }
        Button(
            onClick = onSave,
            enabled = !uiState.saving,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.twin_save)) }
    }
}

@Preview
@Composable
private fun TwinScreenPreview() {
    AstrTheme { TwinScreen(TwinUiState(form = TwinForm(), saved = true), {}, {}, {}) }
}
