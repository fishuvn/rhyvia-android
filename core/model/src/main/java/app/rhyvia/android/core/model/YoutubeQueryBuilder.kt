package app.rhyvia.android.core.model

import java.net.URI
import kotlin.math.round

/**
 * Platform-independent YouTube gameplay search query builder, curated URL sanitizer,
 * and chart level parser matching maimap/lib/songs/youtube.ts byte-for-byte.
 */
object YoutubeQueryBuilder {
    private val allowedYoutubeHosts =
        setOf(
            "www.youtube.com",
            "youtube.com",
            "m.youtube.com",
            "youtu.be",
        )
    private val youtubeVideoIdRegex = Regex("^[A-Za-z0-9_-]{11}$")
    private val positiveIntRegex = Regex("^\\d+$")
    private val videoPathRegex = Regex("^/(?:shorts|live|embed)/([A-Za-z0-9_-]{11})/?$")
    private val decimalLevelRegex = Regex("^(\\d{1,2}\\.\\d)$")
    private val plusLevelRegex = Regex("^(\\d{1,2})\\+$")
    private val intLevelRegex = Regex("^(\\d{1,2})$")
    private const val MAX_TIMESTAMP_SECONDS = 86_400 * 7
    private const val MAX_LEVEL_VALUE = 99.9

    /**
     * Composes `[gameName, title, difficulty, chartType, "gameplay"]`, trims each segment,
     * drops blank segments, joins with single ASCII space, and encodes `search_query` using
     * WHATWG application/x-www-form-urlencoded rules (matching JS `URLSearchParams`).
     */
    fun buildGameplaySearchUrl(
        gameName: String,
        title: String,
        difficulty: String? = null,
        chartType: String? = null,
    ): String {
        val query =
            listOfNotNull(gameName, title, difficulty, chartType, "gameplay")
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(separator = " ")

        return "https://www.youtube.com/results?search_query=${encodeFormUrlComponent(query)}"
    }

    /**
     * Strictly validates and canonicalizes a curated YouTube URL to
     * `https://www.youtube.com/watch?v=<videoId>` (plus validated integer `&t=<sec>` if present).
     * Rejects non-HTTPS schemes, non-default ports, credentials, and non-YouTube hosts.
     */
    fun sanitizeCuratedYoutubeUrl(raw: String?): String? {
        val parsed =
            raw
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { runCatching { URI(it) }.getOrNull() }
                ?.takeIf { isTrustedYoutubeUri(it) }
                ?: return null

        val host = parsed.host?.lowercase() ?: return null
        val queryParams = parseRawQuery(parsed.rawQuery)
        val videoId = extractVideoId(host, parsed.rawPath ?: "", queryParams) ?: return null
        val timestampSeconds = parseValidTimestamp(queryParams["t"])

        return if (timestampSeconds != null) {
            "https://www.youtube.com/watch?v=$videoId&t=$timestampSeconds"
        } else {
            "https://www.youtube.com/watch?v=$videoId"
        }
    }

    /**
     * Parses a chart level display string into a numeric value:
     * `"13+"` -> `13.7`, `"14"` -> `14.0`, `"14.9"` -> `14.9`, `"?"` -> `null`.
     */
    fun parseLevelValue(levelDisplay: String?): Double? {
        val trimmed = levelDisplay?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val decimal =
            decimalLevelRegex
                .matchEntire(trimmed)
                ?.groupValues
                ?.get(1)
                ?.toDoubleOrNull()
        val plus =
            plusLevelRegex
                .matchEntire(trimmed)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?.let { round((it + 0.7) * 10.0) / 10.0 }
        val integer =
            intLevelRegex
                .matchEntire(trimmed)
                ?.groupValues
                ?.get(1)
                ?.toDoubleOrNull()
        return (decimal ?: plus ?: integer)?.takeIf { it in 0.0..MAX_LEVEL_VALUE }
    }

    private fun parseValidTimestamp(rawTimestamp: String?): Long? =
        rawTimestamp
            ?.takeIf { positiveIntRegex.matches(it) }
            ?.toLongOrNull()
            ?.takeIf { it in 0L..MAX_TIMESTAMP_SECONDS.toLong() }

    /**
     * Exact WHATWG application/x-www-form-urlencoded byte serializer:
     * - 0x20 (space) -> '+'
     * - '*', '-', '.', '_', '0'-'9', 'A'-'Z', 'a'-'z' -> literal ASCII
     * - all other UTF-8 bytes -> uppercase %XX
     */
    internal fun encodeFormUrlComponent(input: String): String {
        val bytes = input.toByteArray(Charsets.UTF_8)
        val sb = StringBuilder(bytes.size * 2)
        for (rawByte in bytes) {
            val b = rawByte.toInt() and 0xFF
            when {
                b == 0x20 -> sb.append('+')
                isFormUrlUnreserved(b) -> sb.append(b.toChar())
                else -> {
                    sb.append('%')
                    sb.append(HEX_DIGITS[b ushr 4])
                    sb.append(HEX_DIGITS[b and 0x0F])
                }
            }
        }
        return sb.toString()
    }

    private fun isFormUrlUnreserved(b: Int): Boolean =
        b in 'A'.code..'Z'.code ||
            b in 'a'.code..'z'.code ||
            b in '0'.code..'9'.code ||
            b == '*'.code ||
            b == '-'.code ||
            b == '.'.code ||
            b == '_'.code

    private fun isTrustedYoutubeUri(uri: URI): Boolean {
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        return scheme == "https" &&
            uri.port == -1 &&
            uri.rawUserInfo.isNullOrEmpty() &&
            host != null &&
            host in allowedYoutubeHosts
    }

    private fun extractVideoId(
        host: String,
        path: String,
        queryParams: Map<String, String>,
    ): String? =
        when {
            host == "youtu.be" -> path.removePrefix("/").takeIf { youtubeVideoIdRegex.matches(it) }
            path == "/watch" -> queryParams["v"]?.takeIf { youtubeVideoIdRegex.matches(it) }
            else -> videoPathRegex.matchEntire(path)?.groupValues?.get(1)
        }

    private fun parseRawQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) pair.substring(0, eq) else pair
            val value = if (eq >= 0) pair.substring(eq + 1) else ""
            if (key.isNotEmpty() && !result.containsKey(key)) {
                result[key] = value
            }
        }
        return result
    }

    private val HEX_DIGITS = "0123456789ABCDEF".toCharArray()
}
