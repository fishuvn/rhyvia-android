package app.rhyvia.android.core.network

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
) {
    val isSupabaseConfigured: Boolean
        get() = supabaseUrl.startsWith("https://") && supabaseAnonKey.isNotBlank()

    val metaEndpointUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/v1/meta"

    val songsEndpointUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/songs"

    val venuesBoundsEndpointUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/venues/bounds"

    val venuesNearbyEndpointUrl: String
        get() = "${webOrigin.trimEnd('/')}/api/venues/nearby"

    fun venueDetailEndpointUrl(slug: String): String = "${webOrigin.trimEnd('/')}/api/venues/$slug"

    val supabaseRestGamesUrl: String
        get() = "${supabaseUrl.trimEnd('/')}/rest/v1/games"

    fun supabaseRestTableUrl(table: String): String = "${supabaseUrl.trimEnd('/')}/rest/v1/$table"

    fun supabaseRpcUrl(rpcName: String): String = "${supabaseUrl.trimEnd('/')}/rest/v1/rpc/$rpcName"

    fun supabaseFunctionUrl(functionName: String): String = "${supabaseUrl.trimEnd('/')}/functions/v1/$functionName"

    val oauthRedirectUri: String
        get() = "$oauthCallbackScheme://auth/callback"
}
