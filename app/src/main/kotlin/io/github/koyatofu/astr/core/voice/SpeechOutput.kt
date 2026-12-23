package io.github.koyatofu.astr.core.voice

import io.github.koyatofu.astr.core.text.WEB_LINK

/** 文字を声にする部品（C2-2）。 */
interface SpeechOutput {
    /** 1 文を読み上げ、読み終えたら返る。途中でキャンセルすると、すぐ音を止める。 */
    suspend fun speak(text: String): Result<Unit>
}

/** 読み上げに向かない印（Markdown の記号など）を外し、アプリの名前を読める形にする。読むものが残らなければ null。 */
fun spokenForm(sentence: String): String? = sentence
    .replace(WEB_LINK, "リンク")
    .replace(APP_NAME, "アスター")
    .replace(MARKS, "")
    .trim()
    .takeIf { text -> text.any(Char::isLetterOrDigit) }

private val APP_NAME = Regex("(?<![A-Za-z])ASTR(?![A-Za-z])")
private val MARKS = Regex("[*_`#>|]+|^\\s*[-・]\\s+")
