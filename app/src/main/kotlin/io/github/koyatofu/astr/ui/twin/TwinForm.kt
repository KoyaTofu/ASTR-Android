package io.github.koyatofu.astr.ui.twin

import io.github.koyatofu.astr.arch.remote.Receipt
import io.github.koyatofu.astr.data.settings.PersonalityAnswers
import io.github.koyatofu.astr.data.settings.Politeness
import io.github.koyatofu.astr.data.settings.TwinColor
import io.github.koyatofu.astr.data.settings.TwinProfile
import io.github.koyatofu.astr.data.settings.TwinShape
import io.github.koyatofu.astr.feature.profile.SpeechChange
import io.github.koyatofu.astr.feature.profile.TwinProfileFeature
import io.github.koyatofu.astr.remote.UserRemote
import io.github.koyatofu.astr.ui.problem

/** 双子の名前、象徴、話し方、性格の質問の欄。はじめての設定の画面と、双子の画面で使う。 */
data class TwinForm(
    val name: String = "",
    val color: TwinColor = TwinColor.WHITE,
    val shape: TwinShape = TwinShape.CIRCLE,
    val politeness: Politeness = Politeness.NONE,
    val dialect: String = "",
    val callMe: String = "",
    val replyNote: String = "",
    val answers: PersonalityAnswers = PersonalityAnswers()
) {
    /** 名前と象徴だけを [other] と同じにする。 */
    fun withSymbolOf(other: TwinForm) =
        copy(name = other.name, color = other.color, shape = other.shape)

    /** 話し方だけを [other] と同じにする。 */
    fun withSpeechOf(other: TwinForm) = copy(
        politeness = other.politeness,
        dialect = other.dialect,
        callMe = other.callMe,
        replyNote = other.replyNote
    )

    companion object {
        fun of(twin: TwinProfile) = TwinForm(
            twin.name.orEmpty(),
            twin.color,
            twin.shape,
            twin.politeness,
            twin.dialect.orEmpty(),
            twin.callMe.orEmpty(),
            twin.replyNote.orEmpty(),
            twin.answers
        )
    }
}

/** 名前、色、形のどれかが [before] から変わっていれば保存する。断られたか失敗したら、理由を返す。 */
internal suspend fun UserRemote.saveSymbol(form: TwinForm, before: TwinForm): String? {
    val same = form.name == before.name && form.color == before.color && form.shape == before.shape
    return if (same) null else setTwin(form.name, form.color, form.shape).problemUnlessSame()
}

/** 話し方のうち、[before] から変わったものだけを保存する。 */
internal suspend fun UserRemote.saveSpeech(form: TwinForm, before: TwinForm): String? {
    val change = SpeechChange(
        politeness = form.politeness.takeIf { it != before.politeness },
        dialect = form.dialect.takeIf { it != before.dialect },
        callMe = form.callMe.takeIf { it != before.callMe },
        replyNote = form.replyNote.takeIf { it != before.replyNote }
    )
    return if (change == SpeechChange()) null else setSpeech(change).problemUnlessSame()
}

internal suspend fun UserRemote.saveAnswers(form: TwinForm, before: TwinForm): String? =
    if (form.answers == before.answers) {
        null
    } else {
        answerPersonality(form.answers).problemUnlessSame()
    }

// 「変わっていない」は、望みどおりなので、理由を出さない
private fun Receipt<Unit>.problemUnlessSame(): String? =
    problem().takeIf { it != TwinProfileFeature.UNCHANGED }
