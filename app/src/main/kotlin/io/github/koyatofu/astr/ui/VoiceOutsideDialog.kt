package io.github.koyatofu.astr.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.koyatofu.astr.R

/** 声を端末の外に送ってよいかを聞く窓。どちらかを選ぶまで閉じない。 */
@Composable
internal fun VoiceOutsideDialog(onAnswer: (allowed: Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.voice_outside_title)) },
        text = { Text(stringResource(R.string.voice_outside_text)) },
        confirmButton = {
            TextButton(onClick = { onAnswer(true) }) {
                Text(stringResource(R.string.voice_outside_allow))
            }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer(false) }) {
                Text(stringResource(R.string.voice_outside_deny))
            }
        }
    )
}
