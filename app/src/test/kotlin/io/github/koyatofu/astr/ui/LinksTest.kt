package io.github.koyatofu.astr.ui

import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksTest {
    // region 吹き出しの中の URL

    /**
     * 番号：TEST-CONV-76
     * 確かめること：文の中の URL だけが、押せるリンクになること。
     * 成功の条件：文字は変わらず、押すとその URL が渡る。すぐ後の日本語、句点、かっこは URL に入らない。
     */
    @Test
    fun urls_becomeLinks() {
        val text = "見て https://example.com/a?b=1&c=2。次は" +
            "（http://example.org/x_y）と、https://example.com/を。"
        val opened = mutableListOf<String>()
        val shown = linked(text) { opened += it }
        assertEquals(text, shown.text)
        val links = shown.getLinkAnnotations(0, text.length)
        assertEquals(
            listOf(
                "https://example.com/a?b=1&c=2",
                "http://example.org/x_y",
                "https://example.com/"
            ),
            links.map { text.substring(it.start, it.end) }
        )
        val first = links.first().item as LinkAnnotation.Clickable
        first.linkInteractionListener?.onClick(first)
        assertEquals("https://example.com/a?b=1&c=2", opened.single())
        assertTrue(linked("リンクなし") {}.getLinkAnnotations(0, 5).isEmpty())
    }

    // endregion
}
