package io.github.koyatofu.astr.ui.conversation

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.frontdesk.Activity
import io.github.koyatofu.astr.frontdesk.FrontDeskState
import io.github.koyatofu.astr.frontdesk.Notice
import io.github.koyatofu.astr.ui.theme.AstrColors
import io.github.koyatofu.astr.ui.theme.AstrTheme
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@Composable
fun ConversationRoute(
    onOpenSettings: () -> Unit,
    onOpenTimetable: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ConversationViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_START) { viewModel.onStart() }
    val startVoice = rememberVoiceStarter(viewModel::onStartVoice)
    ConversationScreen(
        uiState = uiState,
        actions = ConversationActions(
            onOpenSettings = onOpenSettings,
            onOpenTimetable = onOpenTimetable,
            onStartQuiet = viewModel::onStartQuiet,
            onReleaseQuiet = viewModel::onReleaseQuiet,
            onStopTimer = viewModel::onStopTimer,
            onForget = viewModel::onForget,
            onKeepMemory = viewModel::onKeepMemory,
            onDismissForgetProblem = viewModel::onDismissForgetProblem,
            onStartVoice = { startVoice(false) },
            onAllowMicrophone = { startVoice(true) },
            onStopSpeaking = viewModel::onStopSpeaking,
            onEndVoice = viewModel::onEndVoice,
            onDraftChanged = viewModel::onDraftChanged,
            onSend = viewModel::onSend,
            onInputCleared = viewModel::onInputCleared,
            onRetry = viewModel::onRetry,
            onDismissNotice = viewModel::onDismissNotice,
            onDismissBudgetNotice = viewModel::onDismissBudgetNotice
        ),
        modifier = modifier
    )
}

/**
 * マイクの権限がなければ Android に聞いてから、声の会話を始める。
 *
 * 前に断られていると、Android は何も出さずに断る。そのとき案内から押していたら（引数が true）、設定を開く。
 */
@Composable
private fun rememberVoiceStarter(onStartVoice: () -> Unit): (Boolean) -> Unit {
    val context = LocalContext.current
    val activity = LocalActivity.current
    var fromNotice by remember { mutableStateOf(false) }
    var couldAskAgain by remember { mutableStateOf(false) }
    fun canAskAgain() =
        activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == true
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { granted ->
        val refused = granted[Manifest.permission.RECORD_AUDIO] == false
        // 前も今も聞き直せないなら、Android は確認を出していない
        if (refused && fromNotice && !couldAskAgain && !canAskAgain()) {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                )
            )
        }
        // 断られていれば、窓口係が案内を出す
        onStartVoice()
    }
    return { pressedNotice ->
        fromNotice = pressedNotice
        couldAskAgain = canAskAgain()
        val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) onStartVoice() else launcher.launch(VOICE_PERMISSIONS)
    }
}

/** 会話の画面で押せるもの。 */
data class ConversationActions(
    val onOpenSettings: () -> Unit = {},
    val onOpenTimetable: () -> Unit = {},
    val onStartQuiet: (Duration?) -> Unit = {},
    val onReleaseQuiet: () -> Unit = {},
    val onStopTimer: (Long) -> Unit = {},
    val onForget: (Long) -> Unit = {},
    val onKeepMemory: () -> Unit = {},
    val onDismissForgetProblem: () -> Unit = {},
    val onStartVoice: () -> Unit = {},
    val onAllowMicrophone: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
    val onEndVoice: () -> Unit = {},
    val onDraftChanged: (String) -> Unit = {},
    val onSend: (String) -> Unit = {},
    val onInputCleared: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
    val onDismissBudgetNotice: () -> Unit = {}
)

@Composable
fun ConversationScreen(
    uiState: ConversationUiState,
    actions: ConversationActions,
    modifier: Modifier = Modifier
) {
    Surface(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.safeDrawingPadding()) {
            Header(uiState.microphoneInUse, actions)
            Banners(uiState, actions)
            uiState.timers.forEach { TimerItem(it, actions.onStopTimer) }
            Bubbles(uiState.bubbles, actions.onRetry, Modifier.weight(1f))
            Orb(uiState.desk, actions)
            InputRow(uiState.sentText, uiState.sending, actions)
            VoiceButtons(uiState.desk, actions)
        }
    }
}

@Composable
private fun Header(microphoneInUse: Boolean, actions: ConversationActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.weight(1f))
        if (microphoneInUse) {
            Text(
                stringResource(R.string.conversation_mic_in_use),
                color = AstrColors.Listening,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .background(AstrColors.ListeningDim, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            )
        }
        QuietMenu(actions.onStartQuiet)
        IconButton(onClick = actions.onOpenSettings) {
            Icon(
                painterResource(R.drawable.ic_settings),
                contentDescription = stringResource(R.string.settings_open)
            )
        }
    }
}

@Composable
private fun QuietMenu(onStart: (Duration?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                painterResource(R.drawable.ic_quiet),
                contentDescription = stringResource(R.string.quiet_start)
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            QUIET_LENGTHS.forEach { (text, length) ->
                DropdownMenuItem(
                    text = { Text(stringResource(text)) },
                    onClick = {
                        open = false
                        onStart(length)
                    }
                )
            }
        }
    }
}

// region 案内

@Composable
private fun Banners(uiState: ConversationUiState, actions: ConversationActions) {
    val close = stringResource(R.string.conversation_close)
    uiState.quiet?.let { QuietBannerRow(it, actions) }
    if (uiState.needsExactAlarm) ExactAlarmBanner()
    uiState.pendingForget?.let { pending ->
        Banner(
            stringResource(R.string.forget_ask, pending.text),
            stringResource(R.string.forget_keep),
            actions.onKeepMemory
        ) {
            TextButton(onClick = { actions.onForget(pending.id) }) {
                Text(stringResource(R.string.forget_confirm))
            }
        }
    }
    uiState.forgetProblem?.let {
        Banner(stringResource(R.string.problem, it), close, actions.onDismissForgetProblem)
    }
    uiState.desk.notice?.let { notice ->
        Banner(stringResource(notice.text()), close, actions.onDismissNotice) {
            NoticeButton(notice, actions)
        }
    }
    if (uiState.desk.aiTrouble) Banner(stringResource(R.string.conversation_ai_trouble))
    uiState.budgetNotice?.let { level ->
        Banner(
            stringResource(R.string.conversation_budget, level.percent),
            close,
            actions.onDismissBudgetNotice
        )
    }
}

@Composable
private fun ExactAlarmBanner() {
    val context = LocalContext.current
    Banner(stringResource(R.string.timer_needs_permission), stringResource(R.string.notice_allow), {
        // この権限は Android 12 からあり、それより前では案内も出ない
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                context.startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.fromParts("package", context.packageName, null)
                    )
                )
            } catch (e: ActivityNotFoundException) {
                Log.w("ConversationScreen", "権限の設定の画面がない", e)
            }
        }
    })
}

@Composable
private fun TimerItem(timer: TimerRow, onStop: (Long) -> Unit) {
    val name = timer.label ?: stringResource(R.string.timer_no_label)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp)
    ) {
        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(
            timer.remaining ?: stringResource(R.string.timer_time_up),
            color = if (timer.remaining == null) AstrColors.Speaking else AstrColors.Muted
        )
        TextButton(onClick = { onStop(timer.id) }) {
            Text(
                stringResource(
                    if (timer.remaining == null) R.string.timer_stop else R.string.timer_cancel
                )
            )
        }
    }
}

@Composable
private fun QuietBannerRow(quiet: QuietBanner, actions: ConversationActions) {
    if (quiet.releasable) {
        val text = quiet.until?.let { stringResource(R.string.quiet_until, it) }
            ?: stringResource(R.string.quiet_until_released)
        Banner(text, stringResource(R.string.quiet_release), actions.onReleaseQuiet)
    } else {
        Banner(
            stringResource(R.string.quiet_by_timetable, quiet.until.orEmpty()),
            stringResource(R.string.quiet_open_timetable),
            actions.onOpenTimetable
        )
    }
}

@Composable
private fun Banner(
    text: String,
    close: String = "",
    onClose: (() -> Unit)? = null,
    button: @Composable () -> Unit = {}
) {
    Surface(
        color = AstrColors.SpeakingDim,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            Row(
                horizontalArrangement = Arrangement.End,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = if (onClose == null) 12.dp else 0.dp)
            ) {
                button()
                if (onClose != null) TextButton(onClick = onClose) { Text(close) }
            }
        }
    }
}

private fun Notice.text(): Int = when (this) {
    Notice.NO_API_KEY -> R.string.notice_no_api_key
    Notice.MIC_PERMISSION -> R.string.notice_mic_permission
    Notice.QUIET -> R.string.notice_quiet
    Notice.MIC_UNAVAILABLE -> R.string.notice_mic_unavailable
    Notice.VOICE_OUTPUT_FAILED -> R.string.notice_voice_output
    Notice.API_KEY_REJECTED -> R.string.notice_api_key_rejected
    Notice.NO_CREDIT -> R.string.notice_no_credit
    Notice.SPEND_LIMIT -> R.string.notice_spend_limit
    Notice.STORAGE_FAILED -> R.string.notice_storage
}

@Composable
private fun NoticeButton(notice: Notice, actions: ConversationActions) {
    val uriHandler = LocalUriHandler.current
    val (text, onClick) = when (notice) {
        Notice.NO_API_KEY, Notice.API_KEY_REJECTED ->
            R.string.notice_open_settings to actions.onOpenSettings

        Notice.MIC_PERMISSION -> R.string.notice_allow to actions.onAllowMicrophone

        Notice.NO_CREDIT -> R.string.notice_open_console to { uriHandler.openUri(BILLING_URL) }

        Notice.SPEND_LIMIT -> R.string.notice_open_console to { uriHandler.openUri(LIMITS_URL) }

        else -> return
    }
    TextButton(onClick = onClick) { Text(stringResource(text)) }
}

// endregion

// region 吹き出し

@Composable
private fun Bubbles(bubbles: List<Bubble>, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(bubbles.lastOrNull()?.id) { list.scrollToItem(0) }
    // 新しいものを下に置き、いつも一番下が見えるようにする
    LazyColumn(
        state = list,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        items(bubbles.asReversed(), key = { it.id }) { BubbleRow(it, onRetry) }
    }
}

@Composable
private fun BubbleRow(bubble: Bubble, onRetry: () -> Unit) {
    val mine = bubble.speaker == Speaker.USER
    Column(
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        modifier = Modifier.fillMaxWidth()
    ) {
        Surface(
            color = if (mine) AstrColors.UserBubble else AstrColors.TwinBubble,
            border = if (mine) null else BorderStroke(1.dp, AstrColors.TwinBubbleBorder),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 300.dp)
        ) {
            Text(
                bubble.text.ifEmpty { stringResource(R.string.conversation_waiting) },
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
            )
        }
        if (bubble.canRetry) {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.conversation_retry)) }
        }
    }
}

// endregion

// region 話す

@Composable
private fun Orb(desk: FrontDeskState, actions: ConversationActions) {
    val (label, color, dim) = when (desk.activity) {
        Activity.IDLE ->
            Triple(R.string.activity_idle, AstrColors.Idle, AstrColors.IdleDim)

        Activity.LISTENING ->
            Triple(R.string.activity_listening, AstrColors.Listening, AstrColors.ListeningDim)

        Activity.THINKING ->
            Triple(R.string.activity_thinking, AstrColors.Thinking, AstrColors.ThinkingDim)

        Activity.SPEAKING ->
            Triple(R.string.activity_speaking, AstrColors.Speaking, AstrColors.SpeakingDim)
    }
    val tap = when {
        desk.activity == Activity.SPEAKING -> actions.onStopSpeaking
        !desk.inVoice -> actions.onStartVoice
        else -> null
    }
    val tapLabel = stringResource(
        if (desk.activity == Activity.SPEAKING) {
            R.string.conversation_stop
        } else {
            R.string.conversation_talk
        }
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(88.dp)
                .background(dim, CircleShape)
                .border(2.dp, color, CircleShape)
                .clickable(enabled = tap != null, onClickLabel = tapLabel) { tap?.invoke() }
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(color, CircleShape)
            )
        }
        Text(
            stringResource(label),
            color = if (desk.activity == Activity.IDLE) AstrColors.Muted else color,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier.padding(top = 8.dp)
        )
        desk.hearing?.let {
            Text(
                it,
                color = AstrColors.Muted,
                maxLines = 2,
                overflow = TextOverflow.StartEllipsis,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun InputRow(sentText: String?, sending: Boolean, actions: ConversationActions) {
    val input = rememberTextFieldState()
    LaunchedEffect(input) {
        snapshotFlow { input.text.toString() }.collect(actions.onDraftChanged)
    }
    LaunchedEffect(sentText) {
        if (sentText != null) {
            // 送る間に書き足していたら、消さずに残す
            if (input.text.toString() == sentText) input.clearText()
            actions.onInputCleared()
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 16.dp)
    ) {
        OutlinedTextField(
            state = input,
            placeholder = { Text(stringResource(R.string.conversation_input_hint)) },
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
            modifier = Modifier.weight(1f)
        )
        Button(
            onClick = { actions.onSend(input.text.toString()) },
            enabled = !sending && input.text.isNotBlank()
        ) { Text(stringResource(R.string.conversation_send)) }
    }
}

@Composable
private fun VoiceButtons(desk: FrontDeskState, actions: ConversationActions) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        if (desk.inVoice) {
            if (desk.activity == Activity.SPEAKING) {
                Button(onClick = actions.onStopSpeaking, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.conversation_stop))
                }
            }
            OutlinedButton(onClick = actions.onEndVoice, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.conversation_end))
            }
        } else {
            Button(onClick = actions.onStartVoice, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.conversation_talk))
            }
        }
    }
}

// endregion

private const val BILLING_URL = "https://console.anthropic.com/settings/billing"
private const val LIMITS_URL = "https://console.anthropic.com/settings/limits"

/** 聞かないモードの長さ。null は、解除するまで。 */
private val QUIET_LENGTHS = listOf(
    R.string.quiet_length_released to null,
    R.string.quiet_length_30_minutes to 30.minutes,
    R.string.quiet_length_1_hour to 1.hours,
    R.string.quiet_length_3_hours to 3.hours
)

/** 声で話すときに聞く権限。通知は、断られても話せる。 */
private val VOICE_PERMISSIONS =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
    } else {
        arrayOf(Manifest.permission.RECORD_AUDIO)
    }

@Preview
@Composable
private fun ConversationScreenPreview() {
    AstrTheme {
        ConversationScreen(
            uiState = ConversationUiState(
                desk = FrontDeskState(
                    activity = Activity.LISTENING,
                    inVoice = true,
                    notice = Notice.VOICE_OUTPUT_FAILED,
                    hearing = "明日の予定を"
                ),
                microphoneInUse = true,
                budgetNotice = BudgetNotice.NEAR
            ),
            actions = ConversationActions()
        )
    }
}
