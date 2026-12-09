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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

/**
 * Supabase GoTrue REST implementation of [AuthTokenRefresher], [AuthCodeExchanger], and
 * [AuthSessionRevoker].
 *
 * Uses strictly the public anon `apikey` header against `/auth/v1/token` and
 * `/auth/v1/logout?scope=local`, persists server-rotated refresh tokens, and classifies
 * terminal invalid-session errors strictly from documented Supabase Auth `error_code` values.
 */
class SupabaseAuthTokenRefresher(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val json: Json = MetaApiClient.DefaultJson,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val logoutTimeoutMs: Long = DEFAULT_LOGOUT_TIMEOUT_MS,
) : AuthTokenRefresher,
    AuthCodeExchanger,
    AuthSessionRevoker {
    override suspend fun refresh(refreshToken: String): StoredAuthSession? =
        (refreshDetailed(refreshToken) as? TokenRefreshResult.Refreshed)?.session

    override suspend fun refreshDetailed(refreshToken: String): TokenRefreshResult {
        val cleanToken = refreshToken.trim()
        if (!environment.isSupabaseConfigured || cleanToken.isEmpty()) {
            return TokenRefreshResult.TransientOrAmbiguousFailure("Supabase auth is not configured.")
        }
        val payload =
            json.encodeToString(
                RefreshTokenRequestDto.serializer(),
                RefreshTokenRequestDto(refreshToken = cleanToken),
            )
        return postRefreshGrant(jsonBody = payload, fallbackRefreshToken = cleanToken)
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

    override suspend fun revokeCurrentSession(accessToken: String): Boolean {
        val cleanToken = accessToken.trim()
        if (!environment.isSupabaseConfigured || cleanToken.isEmpty()) return false
        return withTimeoutOrNull(logoutTimeoutMs) {
            try {
                val response =
                    httpClient.post(environment.supabaseAuthLogoutUrl) {
                        parameter("scope", "local")
                        header("apikey", environment.supabaseAnonKey)
                        header(HttpHeaders.Authorization, "Bearer $cleanToken")
                        header(HttpHeaders.Accept, "application/json")
                    }
                response.status.value in 200..299
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: IOException) {
                false
            } catch (_: Exception) {
                false
            }
        } ?: false
    }

    private suspend fun postRefreshGrant(
        jsonBody: String,
        fallbackRefreshToken: String,
    ): TokenRefreshResult =
        try {
            val response =
                httpClient.post(environment.supabaseAuthTokenUrl) {
                    parameter("grant_type", GRANT_REFRESH_TOKEN)
                    header("apikey", environment.supabaseAnonKey)
                    header(HttpHeaders.Accept, "application/json")
                    contentType(ContentType.Application.Json)
                    setBody(jsonBody)
                }
            val bodyText = response.bodyAsText()
            classifyRefreshResponse(
                statusCode = response.status.value,
                bodyText = bodyText,
                fallbackRefreshToken = fallbackRefreshToken,
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: IOException) {
            TokenRefreshResult.TransientOrAmbiguousFailure(ex.message)
        } catch (ex: SerializationException) {
            TokenRefreshResult.TransientOrAmbiguousFailure(ex.message)
        } catch (_: Exception) {
            TokenRefreshResult.TransientOrAmbiguousFailure("Token refresh failed.")
        }

    private fun classifyRefreshResponse(
        statusCode: Int,
        bodyText: String,
        fallbackRefreshToken: String,
    ): TokenRefreshResult {
        if (statusCode in 200..299) {
            val session = parseTokenResponse(bodyText, fallbackRefreshToken)
            return if (session != null) {
                TokenRefreshResult.Refreshed(session)
            } else {
                TokenRefreshResult.TransientOrAmbiguousFailure("Malformed token refresh response.")
            }
        }
        val errorDto =
            runCatching {
                json.decodeFromString(SupabaseAuthErrorDto.serializer(), bodyText)
            }.getOrNull()
        val errorCode = errorDto?.errorCode?.trim()?.lowercase().orEmpty()
        val message = errorDto?.resolvedMessage() ?: "Token refresh failed with HTTP $statusCode."
        return if (statusCode in INVALID_SESSION_HTTP_STATUSES && errorCode in DOCUMENTED_INVALID_SESSION_CODES) {
            TokenRefreshResult.InvalidSession(errorCode = errorCode, message = message)
        } else {
            TokenRefreshResult.TransientOrAmbiguousFailure(message = message)
        }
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
        private const val DEFAULT_LOGOUT_TIMEOUT_MS = 5_000L
        private val INVALID_SESSION_HTTP_STATUSES = setOf(400, 401, 403)
        private val DOCUMENTED_INVALID_SESSION_CODES =
            setOf(
                "refresh_token_not_found",
                "refresh_token_already_used",
                "session_not_found",
                "session_expired",
                "user_not_found",
                "user_banned",
            )
    }
}

@Serializable
private data class SupabaseAuthErrorDto(
    @SerialName("error_code") val errorCode: String? = null,
    val msg: String? = null,
    @SerialName("error_description") val errorDescription: String? = null,
    val message: String? = null,
) {
    fun resolvedMessage(): String? =
        listOf(msg, errorDescription, message)
            .firstOrNull { !it.isNullOrBlank() }
            ?.trim()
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
