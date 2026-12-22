package io.github.koyatofu.astr.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** 会話の画面だけで使う色。モックアップの値。 */
object AstrColors {
    val Muted = Color(0xFFA3AEC4)
    val UserBubble = Color(0xFF26314D)
    val TwinBubble = Color(0xFF172A2E)
    val TwinBubbleBorder = Color(0xFF23454A)

    val Idle = Color(0xFF3A4766)
    val IdleDim = Color(0xFF2A3550)
    val Listening = Color(0xFF5FD0C4)
    val ListeningDim = Color(0xFF163B3B)
    val Thinking = Color(0xFF9AA8FF)
    val ThinkingDim = Color(0xFF232A4A)
    val Speaking = Color(0xFFF2B661)
    val SpeakingDim = Color(0xFF3A2C16)
}

private val Night = Color(0xFF0E1320)
private val Card = Color(0xFF151C2D)
private val Ink = Color(0xFFE9EDF5)

private val Scheme = darkColorScheme(
    primary = AstrColors.Listening,
    onPrimary = Night,
    primaryContainer = AstrColors.ListeningDim,
    onPrimaryContainer = Ink,
    secondary = AstrColors.Thinking,
    onSecondary = Night,
    secondaryContainer = AstrColors.IdleDim,
    onSecondaryContainer = Ink,
    background = Night,
    onBackground = Ink,
    surface = Night,
    onSurface = Ink,
    surfaceVariant = Card,
    onSurfaceVariant = AstrColors.Muted,
    surfaceContainerLowest = Night,
    surfaceContainerLow = Card,
    surfaceContainer = Card,
    surfaceContainerHigh = AstrColors.UserBubble,
    surfaceContainerHighest = Card,
    outline = AstrColors.Idle,
    outlineVariant = AstrColors.IdleDim
)

/** アプリ全体のテーマ。スマホの設定や壁紙に関わらず、いつも暗い紺にする。 */
@Composable
fun AstrTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
