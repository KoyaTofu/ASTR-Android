package io.github.koyatofu.astr.ui.settings

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.data.conversation.FailureCause
import io.github.koyatofu.astr.feature.profile.ApiKeyStatus
import io.github.koyatofu.astr.ui.rememberLinkOpener

/**
 * はじめての設定で使う、API キーの欄。決まりは設定の画面と同じ。
 *
 * 保存してあれば「次へ」だけを、なければ「後で」を出す。
 */
@Composable
internal fun ApiKeySetup(onNext: () -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    ClipboardCleaner(uiState.clipboardClearRequested, viewModel::onClipboardCleared)
    if (uiState.saveFailed) {
        Text(
            stringResource(R.string.settings_save_failed),
            color = MaterialTheme.colorScheme.error
        )
    }
    if (uiState.loaded) {
        ApiKeySection(
            uiState,
            SettingsActions(
                onApiKeyInput = viewModel::onApiKeyInput,
                onToggleApiKeyVisible = viewModel::onToggleApiKeyVisible,
                onSaveApiKey = viewModel::onSaveApiKey
            ),
            clearable = false
        )
    }
    if (uiState.apiKeyTail != null) {
        Button(onClick = onNext, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.onboarding_next))
        }
    } else {
        TextButton(
            onClick = onNext,
            enabled = !uiState.checking,
            modifier = Modifier.fillMaxWidth()
        ) { Text(stringResource(R.string.onboarding_later)) }
    }
}

/** 保存できた API キーを、クリップボードに残さない。 */
@Composable
internal fun ClipboardCleaner(requested: Boolean, onCleared: () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(requested) {
        if (requested) {
            context.getSystemService(ClipboardManager::class.java)?.clearPrimaryClip()
            onCleared()
        }
    }
}

@Composable
internal fun ApiKeySection(
    uiState: SettingsUiState,
    actions: SettingsActions,
    clearable: Boolean = true
) {
    SectionCard(stringResource(R.string.settings_api_key)) {
        val tail = uiState.apiKeyTail
        if (tail != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("sk-ant-••••$tail", modifier = Modifier.weight(1f))
                SavedKeyStatus(uiState)
            }
            val status = uiState.apiKeyStatus
            if (status is ApiKeyStatus.Unusable && !uiState.checkingSavedKey) {
                val stopped = status.cause == FailureCause.API_KEY_REJECTED
                Text(
                    stringResource(
                        if (stopped) R.string.settings_api_key_stopped else R.string.key_unchecked
                    ),
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (clearable) {
                OutlinedButton(onClick = actions.onClearApiKeyClick, enabled = !uiState.checking) {
                    Text(stringResource(R.string.settings_api_key_clear))
                }
            }
        } else {
            ApiKeyInput(uiState, actions)
        }
        Links(API_KEY_LINKS)
    }
}

/** 「使えます」は、アプリを開いてから確かめたときだけ出す。確かめる前は「保存済み」。 */
@Composable
private fun SavedKeyStatus(uiState: SettingsUiState) {
    when {
        uiState.checkingSavedKey -> {
            CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp).size(16.dp))
            Text(stringResource(R.string.settings_api_key_checking))
        }

        uiState.apiKeyStatus == ApiKeyStatus.Usable -> Text(
            stringResource(R.string.settings_api_key_usable),
            color = MaterialTheme.colorScheme.primary
        )

        else -> Text(stringResource(R.string.settings_api_key_saved))
    }
}

@Composable
private fun ApiKeyInput(uiState: SettingsUiState, actions: SettingsActions) {
    // 打った文字を伏せる欄。パスワードの欄として扱われ、キーボードに学習されず、コピーもできない
    val field = rememberTextFieldState(uiState.apiKeyInput)
    LaunchedEffect(field) {
        snapshotFlow { field.text.toString() }.collect(actions.onApiKeyInput)
    }
    // 保存できて ViewModel が欄を空にしたら、画面の欄も空にする
    LaunchedEffect(uiState.apiKeyInput) {
        if (uiState.apiKeyInput.isEmpty()) field.clearText()
    }
    OutlinedSecureTextField(
        state = field,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.settings_api_key_hint)) },
        textObfuscationMode = if (uiState.apiKeyVisible) {
            TextObfuscationMode.Visible
        } else {
            TextObfuscationMode.Hidden
        },
        trailingIcon = {
            TextButton(onClick = actions.onToggleApiKeyVisible) {
                Text(
                    stringResource(
                        if (uiState.apiKeyVisible) {
                            R.string.settings_api_key_hide
                        } else {
                            R.string.settings_api_key_show
                        }
                    )
                )
            }
        }
    )
    val status = uiState.apiKeyStatus
    if (status is ApiKeyStatus.Unusable) {
        Text(stringResource(unusableText(status.cause)), color = MaterialTheme.colorScheme.error)
    }
    Button(
        onClick = actions.onSaveApiKey,
        enabled = !uiState.checking,
        modifier = Modifier.fillMaxWidth()
    ) {
        if (uiState.checking) {
            CircularProgressIndicator(modifier = Modifier.padding(end = 8.dp).size(16.dp))
        }
        Text(
            stringResource(
                if (uiState.checking) {
                    R.string.settings_api_key_checking
                } else {
                    R.string.settings_api_key_save
                }
            )
        )
    }
    Text(
        stringResource(R.string.settings_api_key_note),
        style = MaterialTheme.typography.bodySmall
    )
}

private fun unusableText(cause: FailureCause): Int = when (cause) {
    FailureCause.API_KEY_REJECTED -> R.string.settings_api_key_rejected
    FailureCause.NO_NETWORK, FailureCause.DEADLINE -> R.string.settings_api_key_no_network
    else -> R.string.settings_api_key_unchecked
}

@Composable
internal fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
internal fun Links(links: List<Pair<Int, String>>) {
    val openLink = rememberLinkOpener()
    Column {
        links.forEach { (text, url) ->
            TextButton(onClick = { openLink(url) }) { Text(stringResource(text)) }
        }
    }
}

private val API_KEY_LINKS = listOf(
    R.string.settings_link_guide to
        "https://github.com/KoyaTofu/ASTR-Android/blob/main/docs/guides/api-key.md",
    R.string.settings_link_keys to "https://console.anthropic.com/settings/keys",
    R.string.settings_link_limits to "https://console.anthropic.com/settings/limits"
)
