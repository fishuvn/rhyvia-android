package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.MobileMetaResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.isSuccess
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException

sealed interface ApiOutcome<out T> {
    data class Success<T>(
        val data: T,
    ) : ApiOutcome<T>

    data class Failure(
        val error: AppError,
    ) : ApiOutcome<Nothing>
}

class MetaApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersionName: String,
    private val json: Json = DefaultJson,
) {
    suspend fun fetchMeta(): ApiOutcome<MobileMetaResponse> =
        try {
            val response =
                httpClient.get(environment.metaEndpointUrl) {
                    header("X-Rhyvia-Platform", "android")
                    header("X-Rhyvia-App-Version", appVersionName)
                    header("Accept", "application/json")
                }
            if (response.status.isSuccess()) {
                val rawText: String = response.body()
                ApiOutcome.Success(json.decodeFromString(MobileMetaResponse.serializer(), rawText))
            } else {
                ApiOutcome.Failure(
                    AppError(
                        code = CanonicalErrorCode.UNAVAILABLE,
                        message = "Compatibility check failed with HTTP ${response.status.value}.",
                        retryable = response.status.value >= 500 || response.status.value == 429,
                    ),
                )
            }
        } catch (e: IOException) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = e.message ?: "Network error reaching ${environment.metaEndpointUrl}.",
                    retryable = true,
                ),
            )
        } catch (e: SerializationException) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = e.message ?: "Invalid metadata payload from ${environment.metaEndpointUrl}.",
                    retryable = false,
                ),
            )
        }

    companion object {
        val DefaultJson: Json =
            Json {
                ignoreUnknownKeys = true
                isLenient = false
            }
    }
}
