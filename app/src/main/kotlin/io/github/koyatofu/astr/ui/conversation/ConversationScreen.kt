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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.data.conversation.Speaker
import io.github.koyatofu.astr.feature.memory.PendingForget
import io.github.koyatofu.astr.feature.profile.BudgetNotice
import io.github.koyatofu.astr.frontdesk.Activity
import io.github.koyatofu.astr.frontdesk.FrontDeskState
import io.github.koyatofu.astr.frontdesk.Notice
import io.github.koyatofu.astr.ui.VOICE_PERMISSIONS
import io.github.koyatofu.astr.ui.VoiceOutsideDialog
import io.github.koyatofu.astr.ui.rememberLinkOpener
import io.github.koyatofu.astr.ui.theme.AstrColors
import io.github.koyatofu.astr.ui.theme.AstrTheme
import io.github.koyatofu.astr.ui.twin.color
import io.github.koyatofu.astr.ui.twin.shape
import io.github.koyatofu.astr.ui.withLinks
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.time.Instant
import kotlin.time.toJavaInstant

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
            onConfirmRelease = viewModel::onConfirmRelease,
            onKeepQuiet = viewModel::onKeepQuiet,
            onStopTimer = viewModel::onStopTimer,
            onForget = viewModel::onForget,
            onKeepMemory = viewModel::onKeepMemory,
            onDismissProblem = viewModel::onDismissProblem,
            onStartVoice = { startVoice(false) },
            onAllowMicrophone = { startVoice(true) },
            onStopSpeaking = viewModel::onStopSpeaking,
            onEndVoice = viewModel::onEndVoice,
            onDraftChanged = viewModel::onDraftChanged,
            onSend = viewModel::onSend,
            onInputCleared = viewModel::onInputCleared,
            onRetry = viewModel::onRetry,
            onDismissNotice = viewModel::onDismissNotice,
            onDismissKeyLine = viewModel::onDismissKeyLine,
            onAskVoice = viewModel::onAskVoice,
            onVoiceAnswer = viewModel::onVoiceAnswer,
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
    val onStartQuiet: (QuietLength) -> Unit = {},
    val onReleaseQuiet: () -> Unit = {},
    val onConfirmRelease: () -> Unit = {},
    val onKeepQuiet: () -> Unit = {},
    val onStopTimer: (Long) -> Unit = {},
    val onForget: (Long) -> Unit = {},
    val onKeepMemory: () -> Unit = {},
    val onDismissProblem: () -> Unit = {},
    val onStartVoice: () -> Unit = {},
    val onAllowMicrophone: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
    val onEndVoice: () -> Unit = {},
    val onDraftChanged: (String) -> Unit = {},
    val onSend: (String) -> Unit = {},
    val onInputCleared: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDismissNotice: () -> Unit = {},
    val onDismissKeyLine: () -> Unit = {},
    val onAskVoice: () -> Unit = {},
    val onVoiceAnswer: (Boolean) -> Unit = {},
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
            Header(uiState.twin.name, uiState.microphoneInUse, actions)
            Banners(uiState, actions)
            uiState.timers.forEach { TimerItem(it, actions.onStopTimer) }
            ChatRows(uiState.rows, actions.onRetry, Modifier.weight(1f))
            Orb(uiState.desk, uiState.twin, actions)
            InputRow(uiState.sentText, uiState.sending, actions)
            VoiceButtons(uiState.desk, actions)
        }
        uiState.quietAsk?.let { ReleaseDialog(it, actions) }
        if (uiState.askingVoice) VoiceOutsideDialog(actions.onVoiceAnswer)
    }
}

@Composable
private fun Header(name: String?, microphoneInUse: Boolean, actions: ConversationActions) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            name ?: stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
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

// region 案内

@Composable
private fun Banners(uiState: ConversationUiState, actions: ConversationActions) {
    val close = stringResource(R.string.conversation_close)
    uiState.quiet?.let { QuietBannerRow(it, actions) }
    if (uiState.needsExactAlarm) ExactAlarmBanner()
    uiState.pendingForget?.let { ForgetDialog(it, actions) }
    uiState.problem?.let {
        Banner(it, close, actions.onDismissProblem)
    }
    // 会話で断られた案内が出ていれば、同じことを 2 つ並べない
    if (uiState.desk.notice != Notice.API_KEY_REJECTED) {
        uiState.keyLine?.let { KeyBanner(it, actions) }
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
private fun KeyBanner(line: KeyLine, actions: ConversationActions) {
    if (line == KeyLine.REJECTED) {
        Banner(
            stringResource(R.string.notice_api_key_rejected),
            stringResource(R.string.conversation_close),
            actions.onDismissKeyLine
        ) { NoticeButton(Notice.API_KEY_REJECTED, actions) }
        return
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
    ) {
        if (line == KeyLine.CHECKING) CircularProgressIndicator(modifier = Modifier.size(16.dp))
        val text = when (line) {
            KeyLine.CHECKING -> R.string.key_checking
            KeyLine.USABLE -> R.string.key_usable
            else -> R.string.key_unchecked
        }
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodySmall,
            color = AstrColors.Muted
        )
    }
}

/** 忘れるものを全部見せて、忘れていいかを聞く。多いときは、窓の中で送って読む。 */
@Composable
private fun ForgetDialog(pending: PendingForget, actions: ConversationActions) {
    AlertDialog(
        onDismissRequest = actions.onKeepMemory,
        title = { Text(stringResource(R.string.forget_ask)) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(pending.items) { item ->
                    val who = when (item.speaker) {
                        null -> R.string.forget_memory
                        Speaker.USER -> R.string.forget_you
                        Speaker.AI -> R.string.forget_twin
                    }
                    Text(stringResource(who, item.at.toDay(), item.text))
                }
                item { Text(stringResource(R.string.forget_request)) }
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.onForget(pending.id) }) {
                Text(stringResource(R.string.forget_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onKeepMemory) {
                Text(stringResource(R.string.forget_keep))
            }
        }
    )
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
    val text = when {
        quiet.byTimetable -> stringResource(R.string.quiet_by_timetable, quiet.until.orEmpty())
        quiet.until != null -> stringResource(R.string.quiet_until, quiet.until)
        else -> stringResource(R.string.quiet_until_released)
    }
    Banner(text, stringResource(R.string.quiet_release), actions.onReleaseQuiet) {
        if (quiet.byTimetable) {
            TextButton(onClick = actions.onOpenTimetable) {
                Text(stringResource(R.string.quiet_open_timetable))
            }
        }
    }
}

/** うっかり解除しないように確かめる。 */
@Composable
private fun ReleaseDialog(ask: QuietAsk, actions: ConversationActions) = AlertDialog(
    onDismissRequest = actions.onKeepQuiet,
    text = {
        Text(
            stringResource(
                when (ask) {
                    QuietAsk.RELEASE -> R.string.quiet_ask_release
                    QuietAsk.TALK -> R.string.quiet_ask_talk
                }
            )
        )
    },
    confirmButton = {
        TextButton(onClick = actions.onConfirmRelease) {
            Text(
                stringResource(
                    when (ask) {
                        QuietAsk.RELEASE -> R.string.quiet_release
                        QuietAsk.TALK -> R.string.quiet_release_and_talk
                    }
                )
            )
        }
    },
    dismissButton = {
        TextButton(onClick = actions.onKeepQuiet) { Text(stringResource(R.string.quiet_cancel)) }
    }
)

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
    Notice.VOICE_LEAVES_DEVICE -> R.string.notice_voice_outside
    Notice.VOICE_OUTPUT_FAILED -> R.string.notice_voice_output
    Notice.API_KEY_REJECTED -> R.string.notice_api_key_rejected
    Notice.NO_CREDIT -> R.string.notice_no_credit
    Notice.SPEND_LIMIT -> R.string.notice_spend_limit
    Notice.STORAGE_FAILED -> R.string.notice_storage
}

@Composable
private fun NoticeButton(notice: Notice, actions: ConversationActions) {
    val openLink = rememberLinkOpener()
    val (text, onClick) = when (notice) {
        Notice.NO_API_KEY, Notice.API_KEY_REJECTED ->
            R.string.notice_open_settings to actions.onOpenSettings

        Notice.MIC_PERMISSION -> R.string.notice_allow to actions.onAllowMicrophone

        Notice.VOICE_LEAVES_DEVICE ->
            R.string.notice_voice_outside_change to actions.onAskVoice

        Notice.NO_CREDIT -> R.string.notice_open_console to { openLink(BILLING_URL) }

        Notice.SPEND_LIMIT -> R.string.notice_open_console to { openLink(LIMITS_URL) }

        else -> return
    }
    TextButton(onClick = onClick) { Text(stringResource(text)) }
}

// endregion

// region 吹き出し

@Composable
private fun ChatRows(rows: List<ChatRow>, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val list = rememberLazyListState()
    LaunchedEffect(rows.lastOrNull()?.key) { list.scrollToItem(0) }
    // 新しいものを下に置き、いつも一番下が見えるようにする
    LazyColumn(
        state = list,
        reverseLayout = true,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
    ) {
        items(rows.asReversed(), key = { it.key }) { row ->
            when (row) {
                is ChatRow.Day -> DayRow(row.date)
                is ChatRow.Talk -> BubbleRow(row.bubble, onRetry)
            }
        }
    }
}

@Composable
private fun DayRow(date: LocalDate?) = Text(
    date?.let(DAY::format) ?: stringResource(R.string.conversation_today),
    color = AstrColors.Muted,
    style = MaterialTheme.typography.labelMedium,
    textAlign = TextAlign.Center,
    modifier = Modifier
        .fillMaxWidth()
        .padding(vertical = 4.dp)
)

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
                withLinks(bubble.text.ifEmpty { stringResource(R.string.conversation_waiting) }),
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

private fun Instant.toDay(): String = DAY.format(toJavaInstant().atZone(ZoneId.systemDefault()))

private val DAY = DateTimeFormatter.ofPattern("M/d")

private const val BILLING_URL = "https://console.anthropic.com/settings/billing"
private const val LIMITS_URL = "https://console.anthropic.com/settings/limits"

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
