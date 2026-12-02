package app.rhyvia.android.core.model

import java.net.URI

sealed interface RhyviaDeepLink {
    data class VenueDetail(
        val slug: String,
    ) : RhyviaDeepLink

    data object Map : RhyviaDeepLink

    data object Songs : RhyviaDeepLink

    data class ForumThread(
        val threadId: String,
        val postId: String? = null,
    ) : RhyviaDeepLink

    data class Profile(
        val tab: String? = null,
    ) : RhyviaDeepLink
}

/**
 * Strict allowlist validator for in-app notification `deep_link_path` values.
 * Mirrors backend `SAFE_DEEP_LINK_PATH_RE` and rejects external URLs, traversal,
 * control characters, and unallowlisted paths.
 */
object DeepLinkValidator {
    private const val MAX_PATH_LENGTH = 256
    private const val MAX_URI_LENGTH = 512
    private val SAFE_PATH_RE = Regex("^/[a-zA-Z0-9/_?=&%-]+$")
    private val ALLOWED_PROFILE_TABS = setOf("contributions", "security", "notifications")
    private val UNSAFE_ENCODED_TOKENS = listOf("..", "//", "\\", "%2e", "%2f", "%5c")

    val DEFAULT_ALLOWED_APP_LINK_HOSTS: Set<String> =
        setOf("rhyvia.app", "staging.rhyvia.app", "rhyvia-staging.vercel.app")

    fun parse(rawPath: String?): RhyviaDeepLink? {
        val clean = rawPath?.trim().orEmpty()
        if (!hasSafeSyntax(clean)) return null
        val queryIdx = clean.indexOf('?')
        val pathPart = if (queryIdx >= 0) clean.substring(0, queryIdx) else clean
        val queryPart = if (queryIdx >= 0) clean.substring(queryIdx + 1) else null
        return matchRoute(pathPart, parseQueryParams(queryPart))
    }

    /**
     * Validates an inbound HTTPS App Link URI (`https://<allowed-host>/<path>[?<query>]`) and
     * delegates path/query matching to [parse]. Rejects non-HTTPS schemes, untrusted hosts,
     * userInfo/custom ports, and raw or percent-encoded path traversal sequences.
     */
    fun parseAppLinkUri(
        rawUri: String?,
        allowedHosts: Set<String> = DEFAULT_ALLOWED_APP_LINK_HOSTS,
    ): RhyviaDeepLink? {
        val clean = rawUri?.trim().orEmpty()
        if (!hasSafeUriEnvelope(clean)) return null
        val uri = runCatching { URI(clean) }.getOrNull() ?: return null
        if (!isTrustedHttpsAuthority(uri, allowedHosts)) return null
        val rawPath = uri.rawPath.orEmpty()
        val rawQuery = uri.rawQuery
        val relativePath = if (rawQuery.isNullOrEmpty()) rawPath else "$rawPath?$rawQuery"
        return parse(relativePath)
    }

    private fun hasSafeUriEnvelope(clean: String): Boolean {
        if (clean.isEmpty() || clean.length > MAX_URI_LENGTH) return false
        val lowered = clean.lowercase()
        val hasControl = clean.any { it == '\r' || it == '\n' || it == '\t' }
        val withoutScheme = lowered.removePrefix("https://")
        return !hasControl &&
            lowered.startsWith("https://") &&
            UNSAFE_ENCODED_TOKENS.none { token -> withoutScheme.contains(token) }
    }

    private fun isTrustedHttpsAuthority(
        uri: URI,
        allowedHosts: Set<String>,
    ): Boolean {
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        return scheme == "https" &&
            uri.rawUserInfo == null &&
            uri.port == -1 &&
            host != null &&
            host in allowedHosts
    }

    private fun hasSafeSyntax(clean: String): Boolean =
        clean.length in 1..MAX_PATH_LENGTH &&
            SAFE_PATH_RE.matches(clean) &&
            !clean.contains("..") &&
            !clean.startsWith("//")

    private fun matchRoute(
        pathPart: String,
        params: Map<String, String>,
    ): RhyviaDeepLink? =
        when {
            pathPart == "/map" && params.isEmpty() -> RhyviaDeepLink.Map
            pathPart == "/songs" && params.isEmpty() -> RhyviaDeepLink.Songs
            pathPart == "/profile" -> parseProfile(params)
            pathPart.startsWith("/venues/") && params.isEmpty() -> parseVenue(pathPart.removePrefix("/venues/"))
            pathPart.startsWith("/forum/") -> parseForum(pathPart.removePrefix("/forum/"), params)
            else -> null
        }

    private fun parseVenue(slug: String): RhyviaDeepLink? =
        if (!slug.contains('/') && VenueSlugValidator.isValid(slug)) {
            RhyviaDeepLink.VenueDetail(slug)
        } else {
            null
        }

    private fun parseForum(
        threadId: String,
        params: Map<String, String>,
    ): RhyviaDeepLink? {
        if (threadId.contains('/') || !UuidValidator.isValid(threadId)) return null
        val extraKeys = params.keys - setOf("post")
        val postId = params["post"]
        val validPost = postId == null || UuidValidator.isValid(postId)
        return if (extraKeys.isEmpty() && validPost) {
            RhyviaDeepLink.ForumThread(threadId = threadId, postId = postId)
        } else {
            null
        }
    }

    private fun parseProfile(params: Map<String, String>): RhyviaDeepLink? {
        val extraKeys = params.keys - setOf("tab")
        val tab = params["tab"]
        val validTab = tab == null || tab in ALLOWED_PROFILE_TABS
        return if (extraKeys.isEmpty() && validTab) {
            RhyviaDeepLink.Profile(tab = tab)
        } else {
            null
        }
    }

    private fun parseQueryParams(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (pair in query.split('&')) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0 || eqIdx == pair.lastIndex) continue
            result[pair.substring(0, eqIdx)] = pair.substring(eqIdx + 1)
        }
        return result
    }
}
