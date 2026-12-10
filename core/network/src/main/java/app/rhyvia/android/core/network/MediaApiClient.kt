package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.MediaCompleteUploadRequest
import app.rhyvia.android.core.model.MediaCompleteUploadResponse
import app.rhyvia.android.core.model.MediaDeleteResponse
import app.rhyvia.android.core.model.MediaImageVariant
import app.rhyvia.android.core.model.MediaResolvedUrlResponse
import app.rhyvia.android.core.model.MediaUploadAuthorizationRequest
import app.rhyvia.android.core.model.MediaUploadAuthorizationResponse
import app.rhyvia.android.core.model.MediaUploadGrant
import app.rhyvia.android.core.model.UuidValidator
import io.ktor.client.HttpClient
import io.ktor.client.plugins.onUpload
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

enum class MediaUploadPipelineStage {
    AUTHORIZING,
    UPLOADING,
    FINALIZING,
}

interface MediaRemoteDataSource {
    suspend fun authorizeUpload(
        accessToken: String,
        request: MediaUploadAuthorizationRequest,
    ): ApiOutcome<MediaUploadAuthorizationResponse>

    suspend fun uploadBytesToPresignedUrl(
        grant: MediaUploadGrant,
        bytes: ByteArray,
        contentType: String,
        onProgressPercent: ((Int) -> Unit)? = null,
    ): ApiOutcome<Unit>

    suspend fun completeUpload(
        accessToken: String,
        mediaId: String,
        request: MediaCompleteUploadRequest = MediaCompleteUploadRequest(),
    ): ApiOutcome<MediaCompleteUploadResponse>

    suspend fun resolveMediaUrl(
        accessToken: String?,
        mediaId: String,
        variant: MediaImageVariant,
    ): ApiOutcome<MediaResolvedUrlResponse>

    suspend fun deleteMedia(
        accessToken: String,
        mediaId: String,
    ): ApiOutcome<MediaDeleteResponse>

    @Suppress("LongParameterList")
    suspend fun uploadMediaPipeline(
        accessToken: String,
        authorizationRequest: MediaUploadAuthorizationRequest,
        bytes: ByteArray,
        completeRequest: MediaCompleteUploadRequest = MediaCompleteUploadRequest(),
        onStageChanged: ((MediaUploadPipelineStage) -> Unit)? = null,
        onProgressPercent: ((Int) -> Unit)? = null,
    ): ApiOutcome<MediaCompleteUploadResponse>
}

/**
 * Typed M8.6 Media API client coordinating presigned R2 uploads and delivery resolution:
 * - `POST /api/v1/media/upload-authorizations`
 * - `PUT <presigned R2 URL>` (strictly using grant headers only; zero auth/apikey leakage)
 * - `POST /api/v1/media/{mediaId}/complete`
 * - `GET /api/v1/media/{mediaId}/url?variant=...`
 * - `DELETE /api/v1/media/{mediaId}`
 */
class MediaApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersionName: String,
    private val json: Json = MetaApiClient.DefaultJson,
) : MediaRemoteDataSource {
    override suspend fun authorizeUpload(
        accessToken: String,
        request: MediaUploadAuthorizationRequest,
    ): ApiOutcome<MediaUploadAuthorizationResponse> {
        val preflight = validateAuthAndRequest(accessToken, request)
        if (preflight != null) return ApiOutcome.Failure(preflight)
        return executeSafe("authorize media upload") {
            val response =
                httpClient.post(environment.mediaUploadAuthorizationsUrl) {
                    applyMediaApiHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(MediaUploadAuthorizationRequest.serializer(), request))
                }
            val bodyText = response.bodyAsText()
            if (response.status.isSuccess()) {
                ApiOutcome.Success(
                    json.decodeFromString(MediaUploadAuthorizationResponse.serializer(), bodyText),
                )
            } else {
                val retryAfter = VenueApiClient.parseRetryAfterSeconds(response.headers[HttpHeaders.RetryAfter])
                ApiOutcome.Failure(mapMediaApiError(response.status.value, bodyText, "media upload", retryAfter))
            }
        }
    }

    override suspend fun uploadBytesToPresignedUrl(
        grant: MediaUploadGrant,
        bytes: ByteArray,
        contentType: String,
        onProgressPercent: ((Int) -> Unit)?,
    ): ApiOutcome<Unit> {
        val validationError = validatePresignedUploadGrant(grant, bytes)
        if (validationError != null) return ApiOutcome.Failure(validationError)
        val effectiveContentType =
            grant.headers.entries
                .firstOrNull { it.key.equals(HttpHeaders.ContentType, ignoreCase = true) }
                ?.value
                ?.takeIf { it.isNotBlank() }
                ?: contentType
        val parsedContentType =
            runCatching { ContentType.parse(effectiveContentType) }
                .getOrDefault(ContentType.Application.OctetStream)
        return executeSafe("upload media bytes") {
            onProgressPercent?.invoke(0)
            val response =
                httpClient.put(grant.url) {
                    // Presigned R2 PUT strictly sends grant.headers ONLY.
                    // Never send Supabase apikey, Authorization Bearer, or X-Rhyvia-* headers to R2.
                    // Ktor manages Content-Type and Content-Length via ByteArrayContent; setting
                    // Content-Length manually throws UnsafeHeaderException.
                    grant.headers.forEach { (name, value) ->
                        val isManagedByBody =
                            name.equals(HttpHeaders.ContentType, ignoreCase = true) ||
                                name.equals(HttpHeaders.ContentLength, ignoreCase = true)
                        if (!isManagedByBody) {
                            header(name, value)
                        }
                    }
                    onUpload { bytesSentTotal, contentLength ->
                        val total = contentLength ?: bytes.size.toLong()
                        if (total > 0L) {
                            val pct = ((bytesSentTotal * 100L) / total).toInt().coerceIn(0, 100)
                            onProgressPercent?.invoke(pct)
                        }
                    }
                    setBody(ByteArrayContent(bytes = bytes, contentType = parsedContentType))
                }
            if (response.status.isSuccess()) {
                onProgressPercent?.invoke(100)
                ApiOutcome.Success(Unit)
            } else {
                ApiOutcome.Failure(mapPresignedPutError(response.status.value, response.bodyAsText()))
            }
        }
    }

    override suspend fun completeUpload(
        accessToken: String,
        mediaId: String,
        request: MediaCompleteUploadRequest,
    ): ApiOutcome<MediaCompleteUploadResponse> {
        val preflight = validateAuthAndMediaId(accessToken, mediaId)
        if (preflight != null) return ApiOutcome.Failure(preflight)
        return executeSafe("complete media upload") {
            val response =
                httpClient.post(environment.mediaCompleteEndpointUrl(mediaId)) {
                    applyMediaApiHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(MediaCompleteUploadRequest.serializer(), request))
                }
            val bodyText = response.bodyAsText()
            if (response.status.isSuccess()) {
                ApiOutcome.Success(json.decodeFromString(MediaCompleteUploadResponse.serializer(), bodyText))
            } else {
                val retryAfter = VenueApiClient.parseRetryAfterSeconds(response.headers[HttpHeaders.RetryAfter])
                ApiOutcome.Failure(mapMediaApiError(response.status.value, bodyText, "complete upload", retryAfter))
            }
        }
    }

    override suspend fun resolveMediaUrl(
        accessToken: String?,
        mediaId: String,
        variant: MediaImageVariant,
    ): ApiOutcome<MediaResolvedUrlResponse> {
        if (!UuidValidator.isValid(mediaId)) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid media ID.", false))
        }
        return executeSafe("resolve media URL") {
            val response =
                httpClient.get(environment.mediaResolveUrlEndpoint(mediaId)) {
                    applyMediaApiHeaders(accessToken)
                    parameter("variant", variant.wireValue)
                }
            val bodyText = response.bodyAsText()
            if (response.status.isSuccess()) {
                ApiOutcome.Success(json.decodeFromString(MediaResolvedUrlResponse.serializer(), bodyText))
            } else {
                val retryAfter = VenueApiClient.parseRetryAfterSeconds(response.headers[HttpHeaders.RetryAfter])
                ApiOutcome.Failure(mapMediaApiError(response.status.value, bodyText, "media URL", retryAfter))
            }
        }
    }

    override suspend fun deleteMedia(
        accessToken: String,
        mediaId: String,
    ): ApiOutcome<MediaDeleteResponse> {
        val preflight = validateAuthAndMediaId(accessToken, mediaId)
        if (preflight != null) return ApiOutcome.Failure(preflight)
        return executeSafe("delete media") {
            val response =
                httpClient.delete(environment.mediaDeleteEndpointUrl(mediaId)) {
                    applyMediaApiHeaders(accessToken)
                }
            val bodyText = response.bodyAsText()
            if (response.status.isSuccess()) {
                ApiOutcome.Success(json.decodeFromString(MediaDeleteResponse.serializer(), bodyText))
            } else {
                val retryAfter = VenueApiClient.parseRetryAfterSeconds(response.headers[HttpHeaders.RetryAfter])
                ApiOutcome.Failure(mapMediaApiError(response.status.value, bodyText, "delete media", retryAfter))
            }
        }
    }

    @Suppress("LongParameterList")
    override suspend fun uploadMediaPipeline(
        accessToken: String,
        authorizationRequest: MediaUploadAuthorizationRequest,
        bytes: ByteArray,
        completeRequest: MediaCompleteUploadRequest,
        onStageChanged: ((MediaUploadPipelineStage) -> Unit)?,
        onProgressPercent: ((Int) -> Unit)?,
    ): ApiOutcome<MediaCompleteUploadResponse> {
        currentCoroutineContext().ensureActive()
        onStageChanged?.invoke(MediaUploadPipelineStage.AUTHORIZING)
        val authOutcome = authorizeUpload(accessToken, authorizationRequest)
        if (authOutcome is ApiOutcome.Failure) {
            return authOutcome
        }
        val grant = (authOutcome as ApiOutcome.Success).data

        currentCoroutineContext().ensureActive()
        onStageChanged?.invoke(MediaUploadPipelineStage.UPLOADING)
        val putOutcome =
            uploadBytesToPresignedUrl(
                grant = grant.upload,
                bytes = bytes,
                contentType = authorizationRequest.mimeType,
                onProgressPercent = onProgressPercent,
            )
        if (putOutcome is ApiOutcome.Failure) {
            return putOutcome
        }

        currentCoroutineContext().ensureActive()
        onStageChanged?.invoke(MediaUploadPipelineStage.FINALIZING)
        val effectiveComplete =
            if (completeRequest.clientRequestId != null) {
                completeRequest
            } else {
                completeRequest.copy(clientRequestId = authorizationRequest.clientRequestId)
            }
        return completeUpload(accessToken, grant.mediaId, effectiveComplete)
    }

    private fun validateAuthAndRequest(
        accessToken: String,
        request: MediaUploadAuthorizationRequest,
    ): AppError? =
        when {
            accessToken.isBlank() ->
                AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to upload media.", false)
            request.validate() != null ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, request.validate().orEmpty(), false)
            else -> null
        }

    private fun validateAuthAndMediaId(
        accessToken: String,
        mediaId: String,
    ): AppError? =
        when {
            accessToken.isBlank() ->
                AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to manage media.", false)
            !UuidValidator.isValid(mediaId) ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid media ID.", false)
            else -> null
        }

    private fun validatePresignedUploadGrant(
        grant: MediaUploadGrant,
        bytes: ByteArray,
    ): AppError? {
        val declaredContentLength =
            grant.headers.entries
                .firstOrNull { it.key.equals(HttpHeaders.ContentLength, ignoreCase = true) }
                ?.value
                ?.trim()
        val parsedDeclaredLength = declaredContentLength?.toLongOrNull()
        val contentLengthMismatch =
            declaredContentLength != null &&
                (parsedDeclaredLength == null || parsedDeclaredLength != bytes.size.toLong())
        return when {
            !grant.method.equals("PUT", ignoreCase = true) ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Unsupported upload method: ${grant.method}.", false)
            !grant.url.startsWith("https://") && !grant.url.startsWith("http://") ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid presigned upload URL.", false)
            bytes.isEmpty() ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Cannot upload an empty image payload.", false)
            contentLengthMismatch ->
                AppError(
                    CanonicalErrorCode.VALIDATION_ERROR,
                    "Upload Content-Length header does not match payload byte size.",
                    false,
                )
            else -> null
        }
    }

    private fun HttpRequestBuilder.applyMediaApiHeaders(accessToken: String?) {
        if (!accessToken.isNullOrBlank()) {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
        }
        header(HttpHeaders.Accept, "application/json")
        header("X-Rhyvia-Platform", "android")
        header("X-Rhyvia-App-Version", appVersionName)
    }

    private fun mapMediaApiError(
        httpStatus: Int,
        rawBody: String,
        fallbackLabel: String,
        retryAfterSeconds: Int?,
    ): AppError {
        val parsed = NextApiErrorParser.parse(rawBody, json)
        val rawCode = parsed?.code?.uppercase()
        val mappedCode = parseCanonicalCode(rawCode)
        val serverMessage = parsed?.message
        if (mappedCode != null) {
            val defaultRetryable =
                when (rawCode) {
                    "UNCONFIGURED", "PRODUCTION_BUCKET_COLLISION", "STORAGE_ROUTE_MISMATCH" -> false
                    "MAINTENANCE_MODE" -> true
                    else -> defaultRetryableForCode(mappedCode)
                }
            return AppError(
                code = mappedCode,
                message = serverMessage ?: "Media request failed ($fallbackLabel).",
                retryable = parsed?.retryable ?: defaultRetryable,
                retryAfterSeconds = if (mappedCode == CanonicalErrorCode.RATE_LIMITED) retryAfterSeconds else null,
            )
        }
        return SupabaseErrorMapper.mapError(
            httpStatus = httpStatus,
            rawBody = rawBody,
            fallbackLabel = fallbackLabel,
            retryAfterSeconds = retryAfterSeconds,
            json = json,
        )
    }

    private fun mapPresignedPutError(
        httpStatus: Int,
        rawBody: String,
    ): AppError {
        val lowered = rawBody.lowercase()
        val isExpiredSignal =
            httpStatus == 410 ||
                (httpStatus == 403 && (lowered.contains("expired") || lowered.contains("request has expired")))
        return when {
            isExpiredSignal ->
                AppError(
                    code = CanonicalErrorCode.UPLOAD_EXPIRED,
                    message = "Upload link expired before transfer completed. Please retry.",
                    retryable = true,
                )
            httpStatus == 408 || httpStatus == 429 || httpStatus >= 500 ->
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Temporary storage error during upload (HTTP $httpStatus).",
                    retryable = true,
                )
            httpStatus == 403 ->
                AppError(
                    code = CanonicalErrorCode.FORBIDDEN,
                    message = "Storage rejected the upload authorization (HTTP 403).",
                    retryable = false,
                )
            else ->
                AppError(
                    code = CanonicalErrorCode.VALIDATION_ERROR,
                    message = "Storage upload failed with HTTP $httpStatus.",
                    retryable = false,
                )
        }
    }

    private fun parseCanonicalCode(rawCode: String?): CanonicalErrorCode? =
        when (rawCode?.trim()?.uppercase()) {
            "UNAUTHENTICATED" -> CanonicalErrorCode.UNAUTHENTICATED
            "SUSPENDED" -> CanonicalErrorCode.SUSPENDED
            "FORBIDDEN" -> CanonicalErrorCode.FORBIDDEN
            "VALIDATION_ERROR" -> CanonicalErrorCode.VALIDATION_ERROR
            "NOT_FOUND" -> CanonicalErrorCode.NOT_FOUND
            "CONFLICT", "STORAGE_ROUTE_MISMATCH" -> CanonicalErrorCode.CONFLICT
            "RATE_LIMITED" -> CanonicalErrorCode.RATE_LIMITED
            "UPLOAD_EXPIRED" -> CanonicalErrorCode.UPLOAD_EXPIRED
            "UNCONFIGURED", "PRODUCTION_BUCKET_COLLISION", "MAINTENANCE_MODE", "UNAVAILABLE" ->
                CanonicalErrorCode.UNAVAILABLE
            "INTERNAL_ERROR" -> CanonicalErrorCode.INTERNAL_ERROR
            else -> null
        }

    private fun defaultRetryableForCode(code: CanonicalErrorCode): Boolean = code in RETRYABLE_ERROR_CODES

    private suspend fun <T> executeSafe(
        label: String,
        block: suspend () -> ApiOutcome<T>,
    ): ApiOutcome<T> =
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (io: IOException) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = io.message ?: "Network error while attempting to $label.",
                    retryable = true,
                ),
            )
        } catch (_: SerializationException) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Malformed response received while attempting to $label.",
                    retryable = false,
                ),
            )
        } catch (_: Exception) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Could not complete request to $label.",
                    retryable = true,
                ),
            )
        }

    companion object {
        private val RETRYABLE_ERROR_CODES =
            setOf(
                CanonicalErrorCode.UPLOAD_EXPIRED,
                CanonicalErrorCode.RATE_LIMITED,
                CanonicalErrorCode.UNAVAILABLE,
                CanonicalErrorCode.INTERNAL_ERROR,
            )
    }
}
