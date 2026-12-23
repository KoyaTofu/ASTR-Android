package io.github.koyatofu.astr.agent

/** 少しずつ届く文字を、1 文ごとに区切る。つなげると、届いた文字と同じになる。 */
class SentenceSplitter {
    private val buffer = StringBuilder()

    /** 文字を足し、区切れた文を返す。終わりの印の後に閉じ括弧が続くことがあるので、1 文字先を見る。 */
    fun add(text: String): List<String> {
        buffer.append(text)
        val sentences = mutableListOf<String>()
        var start = 0
        for (i in 1 until buffer.length) {
            val ended = buffer[i - 1] in ENDS || (buffer[i - 1] in CLOSERS && i >= 2 && closes(i))
            if (ended && !inLink(i) && buffer[i] !in ENDS && buffer[i] !in CLOSERS && i > start) {
                sentences += buffer.substring(start, i)
                start = i
            }
        }
        buffer.delete(0, start)
        return sentences
    }

    /** 残りを返す。返事が届き終えたときに呼ぶ。 */
    fun flush(): String? = buffer.toString().takeIf { it.isNotEmpty() }.also { buffer.clear() }

    // 半角の「?」や「!」のすぐ後に半角の文字が続くのは、URL などの途中
    private fun inLink(next: Int) = buffer[next - 1] in "!?" && buffer[next] in '!'..'~'

    // 閉じ括弧の前が文の終わりか（「〜です。」 の形）
    private fun closes(end: Int): Boolean {
        var i = end - 1
        while (i >= 0 && buffer[i] in CLOSERS) i--
        return i >= 0 && buffer[i] in ENDS
    }

    private companion object {
        const val ENDS = "。！？!?\n"
        const val CLOSERS = "」』）)】"
    }
}
