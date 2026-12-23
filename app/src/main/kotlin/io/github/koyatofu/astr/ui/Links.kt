package io.github.koyatofu.astr.ui

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import io.github.koyatofu.astr.core.text.WEB_LINK
import io.github.koyatofu.astr.ui.theme.AstrColors

/** ページをブラウザで開く。開けるアプリがなければ、何もしない。 */
@Composable
internal fun rememberLinkOpener(): (String) -> Unit {
    val uriHandler = LocalUriHandler.current
    return { url ->
        try {
            uriHandler.openUri(url)
        } catch (e: IllegalArgumentException) {
            Log.w("Links", "ページを開けるアプリがない", e)
        }
    }
}

/** [text] の中の URL を、押すとブラウザで開くようにする。 */
@Composable
internal fun withLinks(text: String): AnnotatedString {
    val open = rememberLinkOpener()
    return remember(text) { linked(text) { open(it) } }
}

internal fun linked(text: String, onOpen: (String) -> Unit): AnnotatedString =
    buildAnnotatedString {
        var from = 0
        WEB_LINK.findAll(text).forEach { found ->
            append(text.substring(from, found.range.first))
            val url = found.value
            withLink(LinkAnnotation.Clickable(url, LINK_STYLE) { onOpen(url) }) { append(url) }
            from = found.range.last + 1
        }
        append(text.substring(from))
    }

private val LINK_STYLE = TextLinkStyles(
    SpanStyle(color = AstrColors.Listening, textDecoration = TextDecoration.Underline)
)
