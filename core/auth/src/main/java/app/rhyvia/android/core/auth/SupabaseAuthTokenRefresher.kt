package app.rhyvia.android.core.auth

import app.rhyvia.android.core.network.MetaApiClient
import app.rhyvia.android.core.network.RhyviaEnvironment
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * Supabase GoTrue REST implementation of [AuthTokenRefresher] and [AuthCodeExchanger].
 *
 * Uses strictly the public anon `apikey` header against `/auth/v1/token` and persists
 * server-rotated refresh tokens returned by Supabase Auth.
 */
class SupabaseAuthTokenRefresher(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val json: Json = MetaApiClient.DefaultJson,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
) : AuthTokenRefresher,
    AuthCodeExchanger {
    override suspend fun refresh(refreshToken: String): StoredAuthSession? {
        val cleanToken = refreshToken.trim()
        if (!environment.isSupabaseConfigured || cleanToken.isEmpty()) return null
        val payload =
            json.encodeToString(
                RefreshTokenRequestDto.serializer(),
                RefreshTokenRequestDto(refreshToken = cleanToken),
            )
        return postTokenGrant(
            grantType = GRANT_REFRESH_TOKEN,
            jsonBody = payload,
            fallbackRefreshToken = cleanToken,
        )
    }

    override suspend fun exchangeAuthorizationCode(
        code: String,
        codeVerifier: String,
    ): StoredAuthSession? {
        val cleanCode = code.trim()
        val cleanVerifier = codeVerifier.trim()
        if (!environment.isSupabaseConfigured || cleanCode.isEmpty() || cleanVerifier.isEmpty()) {
            return null
        }
        val payload =
            json.encodeToString(
                PkceTokenRequestDto.serializer(),
                PkceTokenRequestDto(authCode = cleanCode, codeVerifier = cleanVerifier),
            )
        return postTokenGrant(
            grantType = GRANT_PKCE,
            jsonBody = payload,
            fallbackRefreshToken = null,
        )
    }

    private suspend fun postTokenGrant(
        grantType: String,
        jsonBody: String,
        fallbackRefreshToken: String?,
    ): StoredAuthSession? =
        try {
            val response =
                httpClient.post(environment.supabaseAuthTokenUrl) {
                    parameter("grant_type", grantType)
                    header("apikey", environment.supabaseAnonKey)
                    header(HttpHeaders.Accept, "application/json")
                    contentType(ContentType.Application.Json)
                    setBody(jsonBody)
                }
            val bodyText = response.bodyAsText()
            if (response.status.value in 200..299) {
                parseTokenResponse(bodyText, fallbackRefreshToken)
            } else {
                null
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        } catch (_: Exception) {
            null
        }

    private fun parseTokenResponse(
        rawBody: String,
        fallbackRefreshToken: String?,
    ): StoredAuthSession? {
        val dto =
            runCatching {
                json.decodeFromString(SupabaseTokenResponseDto.serializer(), rawBody)
            }.getOrNull() ?: return null
        val accessToken = dto.accessToken?.trim().orEmpty()
        val refreshToken =
            dto.refreshToken?.trim()?.takeIf { it.isNotEmpty() }
                ?: fallbackRefreshToken?.trim().orEmpty()
        val userId = dto.user?.id?.trim().orEmpty()
        val expiresAt = resolveExpiresAtEpochSec(dto)
        val isValid =
            accessToken.isNotEmpty() &&
                refreshToken.isNotEmpty() &&
                userId.isNotEmpty() &&
                expiresAt != null &&
                expiresAt > 0L
        return if (isValid) {
            StoredAuthSession(
                userId = userId,
                accessToken = accessToken,
                refreshToken = refreshToken,
                expiresAtEpochSec = requireNotNull(expiresAt),
                email = dto.user?.email?.trim()?.takeIf { it.isNotEmpty() },
            )
        } else {
            null
        }
    }

    private fun resolveExpiresAtEpochSec(dto: SupabaseTokenResponseDto): Long? =
        dto.expiresAt?.takeIf { it > 0L }
            ?: dto.expiresIn?.takeIf { it > 0L }?.let { ttl -> clockEpochSec() + ttl }

    companion object {
        private const val GRANT_REFRESH_TOKEN = "refresh_token"
        private const val GRANT_PKCE = "pkce"
    }
}

@Serializable
private data class RefreshTokenRequestDto(
    @SerialName("refresh_token") val refreshToken: String,
)

@Serializable
private data class PkceTokenRequestDto(
    @SerialName("auth_code") val authCode: String,
    @SerialName("code_verifier") val codeVerifier: String,
)

@Serializable
private data class SupabaseTokenResponseDto(
    @SerialName("access_token") val accessToken: String? = null,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long? = null,
    @SerialName("expires_at") val expiresAt: Long? = null,
    val user: SupabaseAuthUserDto? = null,
)

@Serializable
private data class SupabaseAuthUserDto(
    val id: String? = null,
    val email: String? = null,
)
