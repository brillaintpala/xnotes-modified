package com.xnotes.platform

import java.net.URLDecoder

/** Reads the name a server gives a download. Android's own reader misses the form that carries other scripts. */
internal object DownloadNames {
    private val EXTENDED = Regex("""filename\*\s*=\s*([^';\s]*)'[^']*'([^;\s]+)""", RegexOption.IGNORE_CASE)
    private val QUOTED = Regex("""filename\s*=\s*"((?:\\.|[^"\\])*)"""", RegexOption.IGNORE_CASE)
    private val BARE = Regex("""filename\s*=\s*([^;"\s][^;]*)""", RegexOption.IGNORE_CASE)

    /** The file name in a Content-Disposition [header], or null when it names none. */
    fun fromDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val name = EXTENDED.find(header)?.let { (charset, encoded) -> runCatching { URLDecoder.decode(encoded.replace("+", "%2B"), charset.ifEmpty { "UTF-8" }) }.getOrNull() }
            ?: QUOTED.find(header)?.let { it.groupValues[1].replace(Regex("""\\(.)"""), "$1").let(::readable) }
            ?: BARE.find(header)?.let { readable(it.groupValues[1].trim()) }
        return name?.substringAfterLast('/')?.substringAfterLast('\\')?.takeIf { it.isNotBlank() }
    }

    private operator fun MatchResult.component1() = groupValues[1]
    private operator fun MatchResult.component2() = groupValues[2]

    /** Headers arrive as Latin-1, but many servers put UTF-8 in them as it is, or percent-encode it. */
    private fun readable(raw: String): String {
        if (Regex("%[0-9A-Fa-f]{2}").containsMatchIn(raw)) {
            runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrNull()?.takeIf { '\uFFFD' !in it }?.let { return it }
        }
        if (raw.all { it.code < 0x80 } || raw.any { it.code > 0xFF }) return raw
        val utf8 = String(raw.toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
        return if ('\uFFFD' in utf8) raw else utf8
    }
}
