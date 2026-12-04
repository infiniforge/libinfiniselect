package io.github.gretchycat.infiniselect

import java.net.URI
import java.net.URLEncoder

/** Android locations can contain literal brackets/spaces; retain existing escapes and IPv6 hosts. */
internal fun locationUri(text: String): URI {
    try { return URI(text) } catch (_: java.net.URISyntaxException) { /* Escape Android path text below. */ }
    val authorityStart = text.indexOf("://").takeIf { it >= 0 }?.plus(3) ?: -1
    val authorityEnd = if (authorityStart >= 0)
        text.indexOfAny(charArrayOf('/', '?', '#'), authorityStart).let { if (it < 0) text.length else it }
        else -1
    val encoded = StringBuilder()
    for ((index, ch) in text.withIndex()) {
        val hostBracket = ch in "[]" && index >= authorityStart && index < authorityEnd
        val validEscape = ch == '%' && index + 2 < text.length &&
            text.substring(index + 1, index + 3).all { it.digitToIntOrNull(16) != null }
        val safe = ch.code >= 128 || ch.isLetterOrDigit() || ch in "-._~:/?#@!$&'()*+,;=" || hostBracket || validEscape
        if (safe && !ch.isWhitespace() && !ch.isISOControl()) encoded.append(ch)
        else encoded.append(URLEncoder.encode(ch.toString(), "UTF-8").replace("+", "%20"))
    }
    return URI(encoded.toString())
}

internal fun relativeFileReference(path: String): String {
    val normalized = path.replace('\\', '/')
    require(normalized.isNotBlank() && !normalized.startsWith('/') && ':' !in normalized &&
        '\u0000' !in normalized && '\r' !in normalized && '\n' !in normalized &&
        normalized.split('/').none { it == ".." }) { "Use a relative filename within the selected directory" }
    return URI(null, null, normalized, null, null).toASCIIString()
}
