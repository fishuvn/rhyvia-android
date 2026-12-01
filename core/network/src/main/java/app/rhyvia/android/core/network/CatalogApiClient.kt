package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.ApiErrorEnvelope
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.SongSearchQuery
import app.rhyvia.android.core.model.SongSearchResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.IOException

interface CatalogRemoteDataSource {
    suspend fun fetchGames(): ApiOutcome<List<Game>>

    suspend fun searchSongs(query: SongSearchQuery): ApiOutcome<SongSearchResponse>
}

/**
 * Typed read-only catalog API client for M2:
 * - Games Directory via public Supabase PostgREST `public.games` (anon key, RLS-enforced)
 * - Song & Chart DB via `GET /api/songs` (pagination, facets, sorting, filtering)
 *
 * Cancellation-safe: never catches or swallows `CancellationException`.
 * Safe read-only retry: retries at most once on transient IO or 429/502/503/504 responses.
 */
class CatalogApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersionName: String,
    private val json: Json = MetaApiClient.DefaultJson,
    private val maxReadRetries: Int = 1,
    private val retryDelayMs: Long = 250L,
) : CatalogRemoteDataSource {
    override suspend fun fetchGames(): ApiOutcome<List<Game>> {
        if (!environment.isSupabaseConfigured) {
            return ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Supabase catalog endpoint is not configured for this environment.",
                    retryable = false,
                ),
            )
        }

        return executeReadWithRetry {
            val response =
                httpClient.get(environment.supabaseRestGamesUrl) {
                    parameter(
                        "select",
                        "id,slug,name,short_name,publisher,accent_color,is_active,sort_order,created_at",
                    )
                    parameter("is_active", "eq.true")
                    parameter("order", "sort_order.asc,name.asc")
                    header("apikey", environment.supabaseAnonKey)
                    header("Authorization", "Bearer ${environment.supabaseAnonKey}")
                    header("Accept", "application/json")
                    header("X-Rhyvia-Platform", "android")
                    header("X-Rhyvia-App-Version", appVersionName)
                }
            decodeGamesResponse(response)
        }
    }

    override suspend fun searchSongs(query: SongSearchQuery): ApiOutcome<SongSearchResponse> {
        val normalized = query.normalized()
        return executeReadWithRetry {
            val response =
                httpClient.get(environment.songsEndpointUrl) {
                    normalized.gameSlug?.let { parameter("game", it) }
                    normalized.query?.let { parameter("q", it) }
                    normalized.genre?.let { parameter("genre", it) }
                    normalized.difficulty?.let { parameter("difficulty", it) }
                    normalized.minLevel?.let { parameter("minLevel", it.toString()) }
                    normalized.maxLevel?.let { parameter("maxLevel", it.toString()) }
                    normalized.version?.let { parameter("version", it) }
                    parameter("sort", normalized.sort.wireValue)
                    parameter("page", normalized.page.toString())
                    parameter("limit", normalized.limit.toString())
                    if (normalized.includeFacets) {
                        parameter("includeFacets", "1")
                    }
                    header("Accept", "application/json")
                    header("X-Rhyvia-Platform", "android")
                    header("X-Rhyvia-App-Version", appVersionName)
                }
            decodeSongsResponse(response)
        }
    }

    private suspend fun decodeGamesResponse(response: HttpResponse): ApiOutcome<List<Game>> {
        val rawBody: String = response.body()
        if (!response.status.isSuccess()) {
            return ApiOutcome.Failure(mapHttpError(response.status.value, rawBody, "games catalog"))
        }
        return try {
            val games = json.decodeFromString(ListSerializer(Game.serializer()), rawBody)
            ApiOutcome.Success(games)
        } catch (_: SerializationException) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Received malformed games catalog response.",
                    retryable = false,
                ),
            )
        }
    }

    private suspend fun decodeSongsResponse(response: HttpResponse): ApiOutcome<SongSearchResponse> {
        val rawBody: String = response.body()
        if (!response.status.isSuccess()) {
            return ApiOutcome.Failure(mapHttpError(response.status.value, rawBody, "song catalog"))
        }
        return try {
            val payload = json.decodeFromString(SongSearchResponse.serializer(), rawBody)
            ApiOutcome.Success(payload)
        } catch (_: SerializationException) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Received malformed song search response.",
                    retryable = false,
                ),
            )
        }
    }

    private suspend fun <T> executeReadWithRetry(block: suspend () -> ApiOutcome<T>): ApiOutcome<T> {
        var attempt = 0
        while (true) {
            val outcome =
                try {
                    block()
                } catch (e: IOException) {
                    ApiOutcome.Failure(
                        AppError(
                            code = CanonicalErrorCode.UNAVAILABLE,
                            message = e.message ?: "Network error while loading RHYVIA catalog.",
                            retryable = true,
                        ),
                    )
                }

            val shouldRetry =
                outcome is ApiOutcome.Failure &&
                    outcome.error.retryable &&
                    attempt < maxReadRetries
            if (!shouldRetry) {
                return outcome
            }
            attempt += 1
            if (retryDelayMs > 0L) {
                delay(retryDelayMs * attempt)
            }
        }
    }

    private fun mapHttpError(
        statusCode: Int,
        rawBody: String,
        resourceLabel: String,
    ): AppError {
        val envelope = runCatching { json.decodeFromString(ApiErrorEnvelope.serializer(), rawBody) }.getOrNull()
        val serverMessage =
            envelope?.message?.takeIf { it.isNotBlank() }
                ?: envelope?.error?.takeIf { it.isNotBlank() }
                ?: "Failed to load $resourceLabel (HTTP $statusCode)."

        return when (statusCode) {
            HTTP_BAD_REQUEST ->
                AppError(
                    code = CanonicalErrorCode.VALIDATION_ERROR,
                    message = serverMessage,
                    retryable = false,
                )
            HTTP_UNAUTHORIZED ->
                AppError(
                    code = CanonicalErrorCode.UNAUTHENTICATED,
                    message = serverMessage,
                    retryable = false,
                )
            HTTP_FORBIDDEN ->
                AppError(
                    code = CanonicalErrorCode.FORBIDDEN,
                    message = serverMessage,
                    retryable = false,
                )
            HTTP_NOT_FOUND ->
                AppError(
                    code = CanonicalErrorCode.NOT_FOUND,
                    message = serverMessage,
                    retryable = false,
                )
            HTTP_TOO_MANY_REQUESTS ->
                AppError(
                    code = CanonicalErrorCode.RATE_LIMITED,
                    message = serverMessage,
                    retryable = true,
                )
            else ->
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = serverMessage,
                    retryable = statusCode in RETRYABLE_SERVER_CODES,
                )
        }
    }

    private companion object {
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_TOO_MANY_REQUESTS = 429
        val RETRYABLE_SERVER_CODES = setOf(502, 503, 504)
    }
}
