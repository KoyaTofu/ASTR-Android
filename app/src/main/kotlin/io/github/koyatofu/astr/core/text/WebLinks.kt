package io.github.koyatofu.astr.core.text

/**
 * 文の中の URL。
 *
 * すぐ後に続く日本語や、文の終わりの記号は含めない。Android の `\w` は日本語にも合うので使わない。
 */
val WEB_LINK = Regex("https?://[A-Za-z0-9_./?=&%#~:+@!$,;*-]*[A-Za-z0-9_/=&%#~+-]")
