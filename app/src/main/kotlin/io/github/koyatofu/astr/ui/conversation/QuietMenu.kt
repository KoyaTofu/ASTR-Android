package io.github.koyatofu.astr.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.ui.theme.AstrColors
import java.time.LocalTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.launch

/** 聞かないモードの長さの選び方。 */
sealed interface QuietLength {
    /** 「ずっと」。解除するまで。 */
    data object Forever : QuietLength

    /** 「何分間」。 */
    data class For(val length: Duration) : QuietLength

    /** 「何時まで」。次に来るその時刻まで。 */
    data class Until(val time: LocalTime) : QuietLength
}

private enum class QuietDialog { FOR, UNTIL }

/** 月の印と、そこから開く「ずっと」「何分間」「何時まで」。 */
@Composable
internal fun QuietMenu(onStart: (QuietLength) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var dialog by rememberSaveable { mutableStateOf<QuietDialog?>(null) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(
                painterResource(R.drawable.ic_quiet),
                contentDescription = stringResource(R.string.quiet_start)
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun item(text: Int, onClick: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(text)) },
                onClick = {
                    open = false
                    onClick()
                }
            )
            item(R.string.quiet_length_forever) { onStart(QuietLength.Forever) }
            item(R.string.quiet_length_for) { dialog = QuietDialog.FOR }
            item(R.string.quiet_length_until) { dialog = QuietDialog.UNTIL }
        }
    }
    val close = { dialog = null }
    when (dialog) {
        QuietDialog.FOR -> QuietForDialog(onStart, close)
        QuietDialog.UNTIL -> QuietUntilDialog(onStart, close)
        null -> Unit
    }
}

@Composable
internal fun QuietForDialog(onStart: (QuietLength) -> Unit, onClose: () -> Unit) {
    var hours by rememberSaveable { mutableIntStateOf(1) }
    var minutes by rememberSaveable { mutableIntStateOf(0) }
    val length = hours.hours + minutes.minutes
    QuietDialogFrame(
        title = R.string.quiet_for_title,
        onStart = { onStart(QuietLength.For(length)) },
        canStart = length > Duration.ZERO,
        onClose = onClose
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            NumberWheel(0..23, hours) { hours = it }
            Text(stringResource(R.string.quiet_hours))
            NumberWheel(0..59, minutes) { minutes = it }
            Text(stringResource(R.string.quiet_minutes))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuietUntilDialog(onStart: (QuietLength) -> Unit, onClose: () -> Unit) {
    val first = remember { LocalTime.now().plusHours(1) }
    val picker = rememberTimePickerState(first.hour, first.minute, is24Hour = true)
    QuietDialogFrame(
        title = R.string.quiet_until_title,
        onStart = { onStart(QuietLength.Until(LocalTime.of(picker.hour, picker.minute))) },
        canStart = true,
        onClose = onClose
    ) {
        TimePicker(picker)
        Text(
            stringResource(R.string.quiet_until_hint),
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun QuietDialogFrame(
    title: Int,
    onStart: () -> Unit,
    canStart: Boolean,
    onClose: () -> Unit,
    content: @Composable () -> Unit
) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(stringResource(title)) },
    text = {
        // 横向きなど、背の低い画面でも全部に届くようにする
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.verticalScroll(rememberScrollState())
        ) { content() }
    },
    confirmButton = {
        TextButton(
            enabled = canStart,
            onClick = {
                onClose()
                onStart()
            }
        ) { Text(stringResource(R.string.quiet_begin)) }
    },
    dismissButton = {
        TextButton(onClick = onClose) { Text(stringResource(R.string.quiet_cancel)) }
    }
)

/** 上下に回して数を選ぶ。真ん中に来た数が選ばれる。数を押しても選べる。 */
@Composable
private fun NumberWheel(numbers: IntRange, selected: Int, onSelect: (Int) -> Unit) {
    val list = rememberLazyListState(initialFirstVisibleItemIndex = selected - numbers.first)
    val scope = rememberCoroutineScope()
    val half = with(LocalDensity.current) { WHEEL_ROW.roundToPx() } / 2
    val center by remember(list, half) {
        derivedStateOf {
            val next = if (list.firstVisibleItemScrollOffset > half) 1 else 0
            numbers.first + list.firstVisibleItemIndex + next
        }
    }
    val select by rememberUpdatedState(onSelect)
    LaunchedEffect(center) { select(center) }
    LazyColumn(
        state = list,
        flingBehavior = rememberSnapFlingBehavior(list),
        contentPadding = PaddingValues(vertical = WHEEL_ROW),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(64.dp)
            .height(WHEEL_ROW * 3)
    ) {
        items(numbers.toList()) { number ->
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .width(64.dp)
                    .height(WHEEL_ROW)
                    .clickable {
                        scope.launch { list.animateScrollToItem(number - numbers.first) }
                    }
            ) {
                Text(
                    number.toString(),
                    style = if (number == center) {
                        MaterialTheme.typography.headlineMedium
                    } else {
                        MaterialTheme.typography.titleMedium
                    },
                    color = if (number == center) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        AstrColors.Muted
                    }
                )
            }
        }
    }
}

private val WHEEL_ROW = 48.dp
