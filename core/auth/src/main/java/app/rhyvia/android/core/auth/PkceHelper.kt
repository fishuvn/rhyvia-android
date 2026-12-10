package app.rhyvia.android.core.auth

import app.rhyvia.android.core.network.RhyviaEnvironment
import java.net.URI
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class PkcePair(
    val state: String,
    val codeVerifier: String,
    val codeChallenge: String,
)

object PkceHelper {
    private val secureRandom = SecureRandom()

    fun generate(): PkcePair {
        val verifierBytes = ByteArray(48).also { secureRandom.nextBytes(it) }
        val stateBytes = ByteArray(24).also { secureRandom.nextBytes(it) }
        val verifier = base64Url(verifierBytes)
        val state = base64Url(stateBytes)
        val challenge = sha256Base64Url(verifier)
        return PkcePair(state = state, codeVerifier = verifier, codeChallenge = challenge)
    }

    fun sha256Base64Url(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.US_ASCII))
        return base64Url(digest)
    }

    private fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

sealed interface AuthCallbackResult {
    data class AuthorizationCode(
        val code: String,
        val state: String?,
    ) : AuthCallbackResult

    data class PasswordRecovery(
        val code: String,
    ) : AuthCallbackResult

    data class Error(
        val errorCode: String,
        val description: String?,
    ) : AuthCallbackResult

    data object Ignored : AuthCallbackResult
}

/**
 * Parses inbound App Links (https://rhyvia.fishu.io.vn/auth/callback, https://rhyvia-staging.vercel.app/auth/callback)
 * and custom scheme callbacks (rhyvia://auth/callback, rhyvia-staging://auth/callback, rhyvia-dev://auth/callback).
 * Rejects untrusted hosts and arbitrary schemes.
 */
object AuthCallbackParser {
    private val allowedHttpsHosts = setOf("rhyvia.fishu.io.vn", "rhyvia-staging.vercel.app")
    private val allowedCustomSchemes = setOf("rhyvia", "rhyvia-staging", "rhyvia-dev")

    fun parse(rawUri: String): AuthCallbackResult {
        val uri = runCatching { URI(rawUri) }.getOrNull() ?: return AuthCallbackResult.Ignored
        val normalizedPath = resolveTrustedPath(uri) ?: return AuthCallbackResult.Ignored
        val queryParams = parseQuery(uri.rawQuery)

        val err = queryParams["error"]?.takeIf { it.isNotBlank() }
        val code = queryParams["code"]?.takeIf { it.isNotBlank() }
        return when {
            err != null ->
                AuthCallbackResult.Error(
                    errorCode = err,
                    description = queryParams["error_description"],
                )
            code == null -> AuthCallbackResult.Ignored
            normalizedPath.startsWith("/auth/reset-password") || queryParams["type"] == "recovery" ->
                AuthCallbackResult.PasswordRecovery(code = code)
            normalizedPath.startsWith("/auth/callback") ->
                AuthCallbackResult.AuthorizationCode(code = code, state = queryParams["state"])
            else -> AuthCallbackResult.Ignored
        }
    }

    /**
     * Verifies that [rawUri] matches the exact OAuth callback endpoint for [environment]
     * (either the flavor's exact custom scheme callback or its exact trusted HTTPS `/auth/callback`).
     */
    fun isExactCallbackForEnvironment(
        rawUri: String,
        environment: RhyviaEnvironment,
    ): Boolean {
        val uri = runCatching { URI(rawUri) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (uri.userInfo != null) return false
        return isExactCustomCallback(uri, scheme, environment) ||
            isExactHttpsCallback(uri, scheme, environment)
    }

    private fun isExactCustomCallback(
        uri: URI,
        scheme: String,
        environment: RhyviaEnvironment,
    ): Boolean {
        val expectedScheme = environment.oauthCallbackScheme.trim().lowercase()
        val host = uri.host?.lowercase() ?: ""
        return scheme == expectedScheme &&
            scheme in allowedCustomSchemes &&
            host == "auth" &&
            uri.path == "/callback"
    }

    private fun isExactHttpsCallback(
        uri: URI,
        scheme: String,
        environment: RhyviaEnvironment,
    ): Boolean {
        val envOrigin = runCatching { URI(environment.webOrigin.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: ""
        val envHost = envOrigin.host?.lowercase() ?: ""
        return scheme == "https" &&
            envOrigin.scheme?.lowercase() == "https" &&
            host == envHost &&
            host in allowedHttpsHosts &&
            uri.port == -1 &&
            uri.path == "/auth/callback"
    }

    private fun resolveTrustedPath(uri: URI): String? {
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: ""
        val path = uri.path ?: ""
        return when {
            scheme == "https" && host in allowedHttpsHosts -> path
            scheme in allowedCustomSchemes && host == "auth" -> "/auth$path"
            else -> null
        }
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        return rawQuery
            .split('&')
            .mapNotNull { part ->
                if (part.isEmpty()) return@mapNotNull null
                val eq = part.indexOf('=')
                if (eq < 0) {
                    URLDecoder.decode(part, "UTF-8") to ""
                } else if (eq == 0) {
                    null
                } else {
                    val key = URLDecoder.decode(part.substring(0, eq), "UTF-8")
                    val value = URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                    key to value
                }
            }.toMap()
    }
}
