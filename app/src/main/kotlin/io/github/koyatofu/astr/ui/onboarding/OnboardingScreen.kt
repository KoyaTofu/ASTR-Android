package io.github.koyatofu.astr.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.ui.VOICE_PERMISSIONS
import io.github.koyatofu.astr.ui.VoiceOutsideDialog
import io.github.koyatofu.astr.ui.settings.ApiKeySetup
import io.github.koyatofu.astr.ui.theme.AstrTheme
import io.github.koyatofu.astr.ui.twin.ChangeForm
import io.github.koyatofu.astr.ui.twin.QuestionFields
import io.github.koyatofu.astr.ui.twin.SpeechFields
import io.github.koyatofu.astr.ui.twin.SymbolFields

@Composable
fun OnboardingRoute(
    onOpenTimetable: () -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: OnboardingViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    // 許可されても断られても、次へ進む。話すときに、もう一度案内する
    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { viewModel.onPermissionsAnswered() }
    LaunchedEffect(uiState.finished) { if (uiState.finished) onFinished() }
    OnboardingScreen(
        uiState = uiState,
        actions = OnboardingActions(
            onConsent = viewModel::onConsent,
            onNext = viewModel::onNext,
            onBack = viewModel::onBack,
            onAllow = { permissions.launch(VOICE_PERMISSIONS) },
            onChange = viewModel::onChange,
            onDecideTwin = viewModel::onDecideTwin,
            onDecideSpeech = viewModel::onDecideSpeech,
            onOpenTimetable = onOpenTimetable,
            onFinish = viewModel::onFinish
        ),
        modifier = modifier
    ) { ApiKeySetup(onNext = { viewModel.onNext(OnboardingStep.API_KEY) }) }
    if (uiState.askingVoice) VoiceOutsideDialog(viewModel::onVoiceAnswer)
}

/** はじめての設定の画面で押せるもの。 */
internal data class OnboardingActions(
    val onConsent: () -> Unit = {},
    val onNext: (OnboardingStep) -> Unit = {},
    val onBack: () -> Unit = {},
    val onAllow: () -> Unit = {},
    val onChange: ChangeForm = {},
    val onDecideTwin: () -> Unit = {},
    val onDecideSpeech: () -> Unit = {},
    val onOpenTimetable: () -> Unit = {},
    val onFinish: () -> Unit = {}
)

@Composable
internal fun OnboardingScreen(
    uiState: OnboardingUiState,
    actions: OnboardingActions,
    modifier: Modifier = Modifier,
    apiKey: @Composable () -> Unit
) {
    Surface(modifier = modifier.fillMaxSize()) {
        val step = uiState.step ?: return@Surface
        val first = step == OnboardingStep.entries.first()
        BackHandler(enabled = !first, onBack = actions.onBack)
        // 次の順番に進んだら、いつも上から見せる
        key(step) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp)
            ) {
                Text(
                    stringResource(step.title),
                    style = MaterialTheme.typography.headlineSmall
                )
                uiState.problem?.let {
                    Text(
                        it,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                StepBody(step, uiState, actions, apiKey)
                if (!first) {
                    TextButton(onClick = actions.onBack, enabled = !uiState.busy) {
                        Text(stringResource(R.string.onboarding_back))
                    }
                }
            }
        }
    }
}

@Composable
private fun StepBody(
    step: OnboardingStep,
    uiState: OnboardingUiState,
    actions: OnboardingActions,
    apiKey: @Composable () -> Unit
) {
    val enabled = !uiState.busy
    when (step) {
        OnboardingStep.CONSENT -> {
            CONSENT_TEXTS.forEach { Text(stringResource(it)) }
            MainButton(R.string.onboarding_consent, enabled, actions.onConsent)
        }

        OnboardingStep.API_KEY -> apiKey()

        OnboardingStep.PERMISSIONS -> {
            Text(stringResource(R.string.onboarding_permissions_text))
            MainButton(R.string.onboarding_allow, enabled, actions.onAllow)
            Later(enabled) { actions.onNext(step) }
        }

        OnboardingStep.TWIN -> {
            SymbolFields(uiState.form, actions.onChange)
            MainButton(R.string.onboarding_decide, enabled, actions.onDecideTwin)
            Later(enabled) { actions.onNext(step) }
        }

        OnboardingStep.SPEECH -> {
            SpeechFields(uiState.form, actions.onChange)
            QuestionFields(uiState.form.answers, actions.onChange)
            MainButton(R.string.onboarding_decide, enabled, actions.onDecideSpeech)
            Later(enabled) { actions.onNext(step) }
        }

        OnboardingStep.TIMETABLE -> {
            Text(stringResource(R.string.onboarding_timetable_text))
            OutlinedButton(
                onClick = actions.onOpenTimetable,
                enabled = enabled,
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.onboarding_open_timetable)) }
            MainButton(R.string.onboarding_finish, enabled, actions.onFinish)
        }
    }
}

@Composable
private fun MainButton(@StringRes text: Int, enabled: Boolean, onClick: () -> Unit) {
    Button(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(text))
    }
}

@Composable
private fun Later(enabled: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.onboarding_later))
    }
}

private val OnboardingStep.title: Int
    get() = when (this) {
        OnboardingStep.CONSENT -> R.string.onboarding_title
        OnboardingStep.API_KEY -> R.string.onboarding_api_key_title
        OnboardingStep.PERMISSIONS -> R.string.onboarding_permissions_title
        OnboardingStep.TWIN -> R.string.onboarding_twin_title
        OnboardingStep.SPEECH -> R.string.onboarding_speech_title
        OnboardingStep.TIMETABLE -> R.string.onboarding_timetable_title
    }

private val CONSENT_TEXTS = listOf(
    R.string.onboarding_about,
    R.string.onboarding_sent,
    R.string.onboarding_voice,
    R.string.onboarding_stored
)

@Preview
@Composable
private fun OnboardingScreenPreview() {
    AstrTheme {
        OnboardingScreen(
            OnboardingUiState(step = OnboardingStep.CONSENT),
            OnboardingActions()
        ) {}
    }
}
