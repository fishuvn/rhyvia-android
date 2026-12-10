package app.rhyvia.android.core.network

import java.net.URLEncoder

enum class OAuthProvider(
    val wireName: String,
    val label: String,
) {
    DISCORD("discord", "Continue with Discord"),
    GOOGLE("google", "Continue with Google"),
}

/**
 * Runtime environment configuration injected from BuildConfig flavors (dev / staging / prod).
 * Contains strictly public non-secret configuration; never holds privileged admin or signing keys.
 */
data class RhyviaEnvironment(
    val name: String,
    val webOrigin: String,
    val supabaseUrl: String,
    val supabaseAnonKey: String,
    val oauthCallbackScheme: String,
    val supportUrl: String = "",
    val supportEmail: String = "",
) {
    val isSupabaseConfigured: Boolean
        get() = supabaseUrl.startsWith("https://") && supabaseAnonKey.isNotBlank()

    val privacyPolicyUrl: String
        get() = "${webOrigin.trimEnd('/')}/privacy"

    val termsOfServiceUrl: String
        get() = "${webOrigin.trimEnd('/')}/terms"

    val accountDeletionUrl: String
        get() = "${webOrigin.trimEnd('/')}/account/delete"

    val validatedSupportUrl: String?
        get() =
            supportUrl
                .trim()
                .takeIf { it.startsWith("https://") && !PLACEHOLDER_RE.containsMatchIn(it) }

    val validatedSupportEmail: String?
        get() =
            supportEmail
                .trim()
                .takeIf { EMAIL_RE.matches(it) && !PLACEHOLDER_RE.containsMatchIn(it) }

    val hasConfiguredSupport: Boolean
        get() = validatedSupportUrl != null || validatedSupportEmail != null

    val metaEndpointUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/v1/meta"

    val songsEndpointUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/songs"

    val venuesBoundsEndpointUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/venues/bounds"

    val venuesNearbyEndpointUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/venues/nearby"

    fun venueDetailEndpointUrl(slug: String): String = "${webOrigin.trimEnd('/')}/api/venues/$slug"

    val mediaUploadAuthorizationsUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/v1/media/upload-authorizations"

    fun mediaCompleteEndpointUrl(mediaId: String): String = "${webOrigin.trimEnd('/')}/api/v1/media/$mediaId/complete"

    fun mediaResolveUrlEndpoint(mediaId: String): String = "${webOrigin.trimEnd('/')}/api/v1/media/$mediaId/url"

    fun mediaDeleteEndpointUrl(mediaId: String): String = "${webOrigin.trimEnd('/')}/api/v1/media/$mediaId"

    val supabaseRestGamesUrl: String
        get() = "${supabaseUrl.trimEnd('/')}/rest/v1/games"

    fun supabaseRestTableUrl(table: String): String = "${supabaseUrl.trimEnd('/')}/rest/v1/$table"

    fun supabaseRpcUrl(rpcName: String): String = "${supabaseUrl.trimEnd('/')}/rest/v1/rpc/$rpcName"

    fun supabaseFunctionUrl(functionName: String): String = "${supabaseUrl.trimEnd('/')}/functions/v1/$functionName"

    val supabaseAuthTokenUrl: String
        get() = "${supabaseUrl.trimEnd('/')}/auth/v1/token"

    val supabaseAuthLogoutUrl: String
        get() = "${supabaseUrl.trimEnd('/')}/auth/v1/logout"

    val oauthRedirectUri: String
        get() = "$oauthCallbackScheme://auth/callback"

    fun supabaseOAuthAuthorizeUrl(
        provider: OAuthProvider,
        codeChallenge: String,
    ): String? {
        val cleanChallenge = codeChallenge.trim()
        if (!isSupabaseConfigured || cleanChallenge.isEmpty() || oauthCallbackScheme.isBlank()) {
            return null
        }
        val base = "${supabaseUrl.trimEnd('/')}/auth/v1/authorize"
        val encodedRedirect = URLEncoder.encode(oauthRedirectUri, Charsets.UTF_8.name())
        val encodedChallenge = URLEncoder.encode(cleanChallenge, Charsets.UTF_8.name())
        return "$base?provider=${provider.wireName}" +
            "&redirect_to=$encodedRedirect" +
            "&code_challenge=$encodedChallenge" +
            "&code_challenge_method=S256"
    }

    companion object {
        private val EMAIL_RE = Regex("^[^\\s@<>]+@[^\\s@<>]+\\.[^\\s@<>]+$")
        private val PLACEHOLDER_RE =
            Regex("example\\.(com|org|net|invalid)|placeholder|todo|replace_with", RegexOption.IGNORE_CASE)
    }
}
