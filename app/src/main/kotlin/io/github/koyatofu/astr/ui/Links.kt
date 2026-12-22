package io.github.koyatofu.astr.ui

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler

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
