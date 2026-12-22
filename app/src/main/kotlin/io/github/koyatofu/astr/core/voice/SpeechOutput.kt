package io.github.koyatofu.astr.core.voice

/** 文字を声にする部品（C2-2）。 */
interface SpeechOutput {
    /** 1 文を読み上げ、読み終えたら返る。途中でキャンセルすると、すぐ音を止める。 */
    suspend fun speak(text: String): Result<Unit>
}

/** 読み上げに向かない印（Markdown の記号など）を外す。読むものが残らなければ null。 */
fun spokenForm(sentence: String): String? = sentence
    .replace(URL, "リンク")
    .replace(MARKS, "")
    .trim()
    .takeIf { text -> text.any(Char::isLetterOrDigit) }

private val URL = Regex("https?://[\\w./?=&%#~:+-]+")
private val MARKS = Regex("[*_`#>|]+|^\\s*[-・]\\s+")
