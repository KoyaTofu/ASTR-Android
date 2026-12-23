package io.github.koyatofu.astr.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SentenceSplitterTest {
    // region 文の区切り

    /**
     * 番号：TEST-CONV-56
     * 確かめること：どこで切れて届いても、同じ文に区切られ、つなげると元の文字と同じになること。
     * 成功の条件：1 文字ずつ渡しても、続いた印と閉じ括弧は前の文に付き、残りは最後に出る。
     */
    @Test
    fun add_splitsAtSentenceEnds() {
        val text = "本当！？「行くよ。」って言ってた。\n3.5 km だって"
        val splitter = SentenceSplitter()

        val sentences = text.flatMap { splitter.add(it.toString()) } +
            listOfNotNull(splitter.flush())

        assertEquals(
            listOf("本当！？", "「行くよ。」", "って言ってた。\n", "3.5 km だって"),
            sentences
        )
        assertEquals(sentences, SentenceSplitter().run { add(text) + listOfNotNull(flush()) })
        assertNull(splitter.flush())
    }

    /**
     * 番号：TEST-CONV-56
     * 確かめること：URL の中の「?」や「!」では、文を切らないこと。
     * 成功の条件：URL が 1 つの文の中に残り、空白か日本語が続く「?」では切れる。
     */
    @Test
    fun add_keepsLinksWhole() {
        val text = "見て https://a.example/?q=1!2 だよ。OK? いいね?次"
        val splitter = SentenceSplitter()
        val sentences = text.flatMap { splitter.add(it.toString()) } +
            listOfNotNull(splitter.flush())
        assertEquals(
            listOf("見て https://a.example/?q=1!2 だよ。", "OK?", " いいね?", "次"),
            sentences
        )
    }

    // endregion
}
