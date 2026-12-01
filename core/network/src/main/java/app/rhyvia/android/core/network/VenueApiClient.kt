package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.ApiErrorEnvelope
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.PublicVenueDetailResponse
import app.rhyvia.android.core.model.VenueBoundsQuery
import app.rhyvia.android.core.model.VenueBoundsResponse
import app.rhyvia.android.core.model.VenueNearbyQuery
import app.rhyvia.android.core.model.VenueNearbyResponse
import app.rhyvia.android.core.model.VenueSlugValidator
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

data class VenueHttpResult<T>(
    val payload: T,
    val cacheMaxAgeSeconds: Int? = null,
)

interface VenueRemoteDataSource {
    suspend fun fetchVenuesInBounds(query: VenueBoundsQuery): ApiOutcome<VenueHttpResult<VenueBoundsResponse>>

    suspend fun fetchNearbyVenues(query: VenueNearbyQuery): ApiOutcome<VenueHttpResult<VenueNearbyResponse>>

    suspend fun fetchVenueDetail(slug: String): ApiOutcome<VenueHttpResult<PublicVenueDetailResponse>>
}

/**
 * Typed M3.2 venue discovery HTTP client:
 * - `GET /api/venues/bounds`
 * - `GET /api/venues/nearby`
 * - `GET /api/venues/{slug}`
 *
 * Cancellation-safe: never swallows `CancellationException`.
 * Respects `Retry-After` on HTTP 429 (never blindly retries rate-limited requests)
 * and parses `Cache-Control` `max-age`/`s-maxage` directives for freshness coordination.
 */
class VenueApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersionName: String,
    private val json: Json = MetaApiClient.DefaultJson,
    private val maxReadRetries: Int = 1,
    private val retryDelayMs: Long = 250L,
) : VenueRemoteDataSource {
    override suspend fun fetchVenuesInBounds(
        query: VenueBoundsQuery,
    ): ApiOutcome<VenueHttpResult<VenueBoundsResponse>> {
        val normalized = query.normalized()
        return executeReadWithRetry {
            val response =
                httpClient.get(environment.venuesBoundsEndpointUrl) {
                    parameter("minLat", normalized.bounds.minLat.toString())
                    parameter("minLng", normalized.bounds.minLng.toString())
                    parameter("maxLat", normalized.bounds.maxLat.toString())
                    parameter("maxLng", normalized.bounds.maxLng.toString())
                    if (normalized.gameSlugs.isNotEmpty()) {
                        parameter("games", normalized.gameSlugs.joinToString(","))
                    }
                    if (normalized.verifiedOnly) parameter("verifiedOnly", "true")
                    if (normalized.workingOnly) parameter("workingOnly", "true")
                    if (normalized.minCabinets > 0) parameter("minCabinets", normalized.minCabinets.toString())
                    normalized.status.wireValue?.let { parameter("status", it) }
                    parameter("limit", normalized.limit.toString())
                    normalized.query?.let { parameter("q", it) }
                    applyCommonHeaders(this)
                }
            decodePayload(response, VenueBoundsResponse.serializer(), "viewport venues")
        }
    }

    override suspend fun fetchNearbyVenues(
        query: VenueNearbyQuery,
    ): ApiOutcome<VenueHttpResult<VenueNearbyResponse>> {
        val normalized = query.normalized()
        return executeReadWithRetry {
            val response =
                httpClient.get(environment.venuesNearbyEndpointUrl) {
                    parameter("lat", normalized.lat.toString())
                    parameter("lng", normalized.lng.toString())
                    parameter("radiusKm", normalized.radiusKm.toString())
                    if (normalized.gameSlugs.isNotEmpty()) {
                        parameter("games", normalized.gameSlugs.joinToString(","))
                    }
                    if (normalized.verifiedOnly) parameter("verifiedOnly", "true")
                    if (normalized.workingOnly) parameter("workingOnly", "true")
                    if (normalized.minCabinets > 0) parameter("minCabinets", normalized.minCabinets.toString())
                    normalized.status.wireValue?.let { parameter("status", it) }
                    parameter("limit", normalized.limit.toString())
                    if (normalized.offset > 0) parameter("offset", normalized.offset.toString())
                    normalized.query?.let { parameter("q", it) }
                    applyCommonHeaders(this)
                }
            decodePayload(response, VenueNearbyResponse.serializer(), "nearby venues")
        }
    }

    override suspend fun fetchVenueDetail(
        slug: String,
    ): ApiOutcome<VenueHttpResult<PublicVenueDetailResponse>> {
        val cleanSlug = slug.trim().lowercase()
        if (!VenueSlugValidator.isValid(cleanSlug)) {
            return ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.VALIDATION_ERROR,
                    message = "Invalid venue slug.",
                    retryable = false,
                ),
            )
        }
        return executeReadWithRetry {
            val response =
                httpClient.get(environment.venueDetailEndpointUrl(cleanSlug)) {
                    applyCommonHeaders(this)
                }
            decodePayload(response, PublicVenueDetailResponse.serializer(), "venue details")
        }
    }

    private fun applyCommonHeaders(builder: io.ktor.client.request.HttpRequestBuilder) {
        builder.header("Accept", "application/json")
        builder.header("X-Rhyvia-Platform", "android")
        builder.header("X-Rhyvia-App-Version", appVersionName)
    }

    private suspend fun <T> decodePayload(
        response: HttpResponse,
        serializer: kotlinx.serialization.KSerializer<T>,
        resourceLabel: String,
    ): ApiOutcome<VenueHttpResult<T>> {
        val rawBody: String = response.body()
        if (!response.status.isSuccess()) {
            val retryAfterSec = parseRetryAfterSeconds(response.headers[HttpHeaders.RetryAfter])
            return ApiOutcome.Failure(
                mapHttpError(response.status.value, rawBody, resourceLabel, retryAfterSec),
            )
        }
        return try {
            val parsed = json.decodeFromString(serializer, rawBody)
            val maxAge = parseCacheControlMaxAge(response.headers[HttpHeaders.CacheControl])
            ApiOutcome.Success(VenueHttpResult(payload = parsed, cacheMaxAgeSeconds = maxAge))
        } catch (_: SerializationException) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Received malformed $resourceLabel response.",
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
                            message = e.message ?: "Network error while loading venues.",
                            retryable = true,
                        ),
                    )
                }

            val shouldRetry =
                outcome is ApiOutcome.Failure &&
                    outcome.error.retryable &&
                    outcome.error.code != CanonicalErrorCode.RATE_LIMITED &&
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
        retryAfterSeconds: Int?,
    ): AppError {
        val envelope =
            runCatching { json.decodeFromString(ApiErrorEnvelope.serializer(), rawBody) }.getOrNull()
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
                    retryAfterSeconds = retryAfterSeconds,
                )
            else ->
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = serverMessage,
                    retryable = statusCode in RETRYABLE_SERVER_CODES,
                )
        }
    }

    companion object {
        private const val HTTP_BAD_REQUEST = 400
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private val RETRYABLE_SERVER_CODES = setOf(502, 503, 504)
        private val MAX_AGE_REGEX = Regex("(?:s-maxage|max-age)=(\\d+)", RegexOption.IGNORE_CASE)

        fun parseRetryAfterSeconds(header: String?): Int? {
            val trimmed = header?.trim() ?: return null
            return trimmed.toIntOrNull()?.takeIf { it > 0 }
        }

        fun parseCacheControlMaxAge(header: String?): Int? {
            if (header.isNullOrBlank()) return null
            if (header.contains("no-store", ignoreCase = true)) return 0
            return MAX_AGE_REGEX.find(header)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }
    }
}
