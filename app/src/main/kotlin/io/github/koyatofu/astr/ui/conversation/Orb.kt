package io.github.koyatofu.astr.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.frontdesk.Activity
import io.github.koyatofu.astr.frontdesk.FrontDeskState
import io.github.koyatofu.astr.ui.theme.AstrColors
import io.github.koyatofu.astr.ui.twin.color
import io.github.koyatofu.astr.ui.twin.shape

/** 双子の象徴。形は双子の形、何もしていないときの色は双子の色にする。 */
@Composable
internal fun Orb(desk: FrontDeskState, twin: TwinProfile, actions: ConversationActions) {
    val (label, color, dim) = when (desk.activity) {
        Activity.IDLE ->
            Triple(R.string.activity_idle, twin.color.color, AstrColors.IdleDim)

        Activity.LISTENING ->
            Triple(R.string.activity_listening, AstrColors.Listening, AstrColors.ListeningDim)

        Activity.THINKING ->
            Triple(R.string.activity_thinking, AstrColors.Thinking, AstrColors.ThinkingDim)

        Activity.SPEAKING ->
            Triple(R.string.activity_speaking, AstrColors.Speaking, AstrColors.SpeakingDim)
    }
    val shape = twin.shape.shape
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
                .background(dim, shape)
                .border(2.dp, color, shape)
                .clickable(enabled = tap != null, onClickLabel = tapLabel) { tap?.invoke() }
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .background(color, shape)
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
