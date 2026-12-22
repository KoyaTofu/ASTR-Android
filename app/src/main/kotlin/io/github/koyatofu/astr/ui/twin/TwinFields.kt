package io.github.koyatofu.astr.ui.twin

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.koyatofu.astr.R
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.TwinColor
import io.github.koyatofu.astr.data.settings.TwinShape
import io.github.koyatofu.astr.ui.theme.AstrColors

/** 欄を変える。古い欄の値で上書きしないよう、変え方を渡す。 */
internal typealias ChangeForm = ((TwinForm) -> TwinForm) -> Unit

/** 名前、色、形の欄。 */
@Composable
internal fun SymbolFields(form: TwinForm, onChange: ChangeForm) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .size(64.dp)
                .background(form.color.color, form.shape.shape)
                .border(2.dp, AstrColors.Idle, form.shape.shape)
        )
        TextRow(form.name, R.string.twin_name) { text -> onChange { it.copy(name = text) } }
        ChoiceRow(R.string.twin_color, TwinColor.entries, form.color, { it.label }) { color ->
            onChange { it.copy(color = color) }
        }
        ChoiceRow(R.string.twin_shape, TwinShape.entries, form.shape, { it.label }) { shape ->
            onChange { it.copy(shape = shape) }
        }
    }
}

/** 話し方の欄。 */
@Composable
internal fun SpeechFields(form: TwinForm, onChange: ChangeForm) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ChoiceRow(
            R.string.twin_politeness,
            Politeness.entries,
            form.politeness,
            { it.label }
        ) { politeness -> onChange { it.copy(politeness = politeness) } }
        TextRow(form.dialect, R.string.twin_dialect) { text ->
            onChange { it.copy(dialect = text) }
        }
        TextRow(form.callMe, R.string.twin_call_me) { text -> onChange { it.copy(callMe = text) } }
        TextRow(form.replyNote, R.string.twin_reply_note) { text ->
            onChange { it.copy(replyNote = text) }
        }
    }
}

/** 性格の 3 つの質問。 */
@Composable
internal fun QuestionFields(answers: PersonalityAnswers, onChange: ChangeForm) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        QuestionRow(R.string.twin_question_worry, WORRY, answers.worry) { answer ->
            onChange { it.copy(answers = it.answers.copy(worry = answer)) }
        }
        QuestionRow(R.string.twin_question_tempo, TEMPO, answers.tempo) { answer ->
            onChange { it.copy(answers = it.answers.copy(tempo = answer)) }
        }
        QuestionRow(
            R.string.twin_question_disagreement,
            DISAGREEMENT,
            answers.disagreement
        ) { answer -> onChange { it.copy(answers = it.answers.copy(disagreement = answer)) } }
    }
}

@Composable
private fun QuestionRow(
    @StringRes title: Int,
    choices: List<Int>,
    chosen: Int?,
    onChoose: (Int) -> Unit
) = ChoiceRow(title, choices.indices.toList(), chosen, { choices[it] }, onChoose)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceRow(
    @StringRes title: Int,
    choices: List<T>,
    chosen: T?,
    label: (T) -> Int,
    onChoose: (T) -> Unit
) {
    Column {
        Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEach { choice ->
                FilterChip(
                    selected = choice == chosen,
                    onClick = { onChoose(choice) },
                    label = { Text(stringResource(label(choice))) }
                )
            }
        }
    }
}

@Composable
private fun TextRow(value: String, @StringRes label: Int, onChange: (String) -> Unit) {
    val field = rememberTextFieldState(value)
    LaunchedEffect(field) { snapshotFlow { field.text.toString() }.collect(onChange) }
    OutlinedTextField(
        state = field,
        label = { Text(stringResource(label)) },
        lineLimits = TextFieldLineLimits.SingleLine,
        modifier = Modifier.fillMaxWidth()
    )
}

internal val TwinColor.color: Color
    get() = when (this) {
        TwinColor.WHITE -> Color(0xFFE9EDF5)
        TwinColor.BLUE -> Color(0xFF6FA8FF)
        TwinColor.GREEN -> Color(0xFF7FD48A)
        TwinColor.YELLOW -> Color(0xFFF0DC6A)
        TwinColor.PINK -> Color(0xFFF59AC0)
        TwinColor.PURPLE -> Color(0xFFB794F6)
    }

internal val TwinShape.shape: Shape
    get() = when (this) {
        TwinShape.CIRCLE -> CircleShape
        TwinShape.SQUARE -> RoundedCornerShape(percent = 20)
        TwinShape.DIAMOND -> CutCornerShape(percent = 50)
        TwinShape.LEAF -> RoundedCornerShape(topStartPercent = 60, bottomEndPercent = 60)
    }

private val TwinColor.label: Int
    get() = when (this) {
        TwinColor.WHITE -> R.string.twin_color_white
        TwinColor.BLUE -> R.string.twin_color_blue
        TwinColor.GREEN -> R.string.twin_color_green
        TwinColor.YELLOW -> R.string.twin_color_yellow
        TwinColor.PINK -> R.string.twin_color_pink
        TwinColor.PURPLE -> R.string.twin_color_purple
    }

private val TwinShape.label: Int
    get() = when (this) {
        TwinShape.CIRCLE -> R.string.twin_shape_circle
        TwinShape.SQUARE -> R.string.twin_shape_square
        TwinShape.DIAMOND -> R.string.twin_shape_diamond
        TwinShape.LEAF -> R.string.twin_shape_leaf
    }

private val Politeness.label: Int
    get() = when (this) {
        Politeness.NONE -> R.string.twin_politeness_none
        Politeness.POLITE -> R.string.twin_politeness_polite
        Politeness.CASUAL -> R.string.twin_politeness_casual
    }

private val WORRY = listOf(
    R.string.twin_worry_listen,
    R.string.twin_worry_together,
    R.string.twin_worry_frank
)
private val TEMPO = listOf(
    R.string.twin_tempo_slow,
    R.string.twin_tempo_normal,
    R.string.twin_tempo_quick
)
private val DISAGREEMENT = listOf(
    R.string.twin_disagreement_soft,
    R.string.twin_disagreement_reason,
    R.string.twin_disagreement_frank
)
