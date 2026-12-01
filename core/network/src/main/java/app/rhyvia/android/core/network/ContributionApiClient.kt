package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CabinetConfirmationResult
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ProblemReportDraft
import app.rhyvia.android.core.model.ProblemReportRecord
import app.rhyvia.android.core.model.UuidValidator
import app.rhyvia.android.core.model.VenueChangePayload
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.model.VenueChangeRequestRecord
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.IOException

interface ContributionRemoteDataSource {
    suspend fun confirmCabinetWorking(
        accessToken: String,
        cabinetId: String,
    ): ApiOutcome<CabinetConfirmationResult>

    suspend fun submitProblemReport(
        accessToken: String,
        reporterId: String,
        draft: ProblemReportDraft,
    ): ApiOutcome<ProblemReportRecord>

    suspend fun fetchMyProblemReports(
        accessToken: String,
        reporterId: String,
        limit: Int = 25,
    ): ApiOutcome<List<ProblemReportRecord>>

    suspend fun submitVenueChangeRequest(
        accessToken: String,
        submittedBy: String,
        draft: VenueChangeRequestDraft,
    ): ApiOutcome<VenueChangeRequestRecord>

    suspend fun fetchMyVenueChangeRequests(
        accessToken: String,
        submittedBy: String,
        limit: Int = 25,
    ): ApiOutcome<List<VenueChangeRequestRecord>>
}

@Serializable
private data class ConfirmCabinetRpcBody(
    @SerialName("p_cabinet_id") val cabinetId: String,
)

@Serializable
private data class ProblemReportInsertBody(
    @SerialName("venue_id") val venueId: String,
    @SerialName("cabinet_id") val cabinetId: String? = null,
    @SerialName("reporter_id") val reporterId: String,
    val category: String,
    val severity: String,
    val title: String,
    val description: String,
    @SerialName("client_request_id") val clientRequestId: String,
)

@Serializable
private data class VenueChangeInsertBody(
    @SerialName("request_type") val requestType: String,
    @SerialName("venue_id") val venueId: String? = null,
    @SerialName("submitted_by") val submittedBy: String,
    val reason: String,
    val payload: VenueChangePayload,
    @SerialName("client_request_id") val clientRequestId: String,
)

class ContributionApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersionName: String,
    private val json: Json = MetaApiClient.DefaultJson,
) : ContributionRemoteDataSource {
    override suspend fun confirmCabinetWorking(
        accessToken: String,
        cabinetId: String,
    ): ApiOutcome<CabinetConfirmationResult> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        if (!UuidValidator.isValid(cabinetId)) return validationError("Invalid cabinet ID.")
        return executeNetwork("cabinet confirmation") {
            val resp =
                httpClient.post(environment.supabaseRpcUrl("confirm_cabinet_working")) {
                    applySupabaseAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(ConfirmCabinetRpcBody(cabinetId = cabinetId.trim())))
                }
            val raw: String = resp.body()
            if (!resp.status.isSuccess()) {
                val err = SupabaseErrorMapper.mapError(resp.status.value, raw, "cabinet confirmation", json = json)
                ApiOutcome.Failure(err)
            } else {
                val timestamp = raw.trim().removeSurrounding("\"")
                ApiOutcome.Success(CabinetConfirmationResult(cabinetId = cabinetId.trim(), confirmedAt = timestamp))
            }
        }
    }

    override suspend fun submitProblemReport(
        accessToken: String,
        reporterId: String,
        draft: ProblemReportDraft,
    ): ApiOutcome<ProblemReportRecord> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        val validationMessage = draft.validate()
        if (validationMessage != null) return validationError(validationMessage)
        val payload =
            ProblemReportInsertBody(
                venueId = draft.venueId.trim(),
                cabinetId = draft.cabinetId?.trim()?.takeIf { it.isNotEmpty() },
                reporterId = reporterId.trim(),
                category = draft.category.wireValue,
                severity = draft.severity.wireValue,
                title = draft.title.trim(),
                description = draft.description.trim(),
                clientRequestId = draft.clientRequestId.trim(),
            )
        return executeNetwork("problem report") {
            val resp =
                httpClient.post(environment.supabaseRestTableUrl("problem_reports")) {
                    applySupabaseAuthHeaders(accessToken)
                    header("Prefer", "return=representation")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(payload))
                }
            decodeSingleRow(resp.status.value, resp.body(), ProblemReportRecord.serializer(), "problem report")
        }
    }

    override suspend fun fetchMyProblemReports(
        accessToken: String,
        reporterId: String,
        limit: Int,
    ): ApiOutcome<List<ProblemReportRecord>> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        return executeNetwork("problem reports") {
            val resp =
                httpClient.get(environment.supabaseRestTableUrl("problem_reports")) {
                    applySupabaseAuthHeaders(accessToken)
                    parameter("reporter_id", "eq.${reporterId.trim()}")
                    parameter("order", "created_at.desc")
                    parameter("limit", limit.coerceIn(1, 50).toString())
                }
            decodeList(resp.status.value, resp.body(), ProblemReportRecord.serializer(), "problem reports")
        }
    }

    override suspend fun submitVenueChangeRequest(
        accessToken: String,
        submittedBy: String,
        draft: VenueChangeRequestDraft,
    ): ApiOutcome<VenueChangeRequestRecord> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        val validationMessage = draft.validate()
        if (validationMessage != null) return validationError(validationMessage)
        val body =
            VenueChangeInsertBody(
                requestType = draft.requestType.wireValue,
                venueId = draft.venueId?.trim()?.takeIf { it.isNotEmpty() },
                submittedBy = submittedBy.trim(),
                reason = draft.reason.trim(),
                payload = draft.payload.normalized(),
                clientRequestId = draft.clientRequestId.trim(),
            )
        return executeNetwork("venue change request") {
            val resp =
                httpClient.post(environment.supabaseRestTableUrl("venue_change_requests")) {
                    applySupabaseAuthHeaders(accessToken)
                    header("Prefer", "return=representation")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(body))
                }
            decodeSingleRow(
                resp.status.value,
                resp.body(),
                VenueChangeRequestRecord.serializer(),
                "venue change request",
            )
        }
    }

    override suspend fun fetchMyVenueChangeRequests(
        accessToken: String,
        submittedBy: String,
        limit: Int,
    ): ApiOutcome<List<VenueChangeRequestRecord>> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        return executeNetwork("venue change requests") {
            val resp =
                httpClient.get(environment.supabaseRestTableUrl("venue_change_requests")) {
                    applySupabaseAuthHeaders(accessToken)
                    parameter("submitted_by", "eq.${submittedBy.trim()}")
                    parameter("order", "created_at.desc")
                    parameter("limit", limit.coerceIn(1, 50).toString())
                }
            decodeList(resp.status.value, resp.body(), VenueChangeRequestRecord.serializer(), "venue change requests")
        }
    }

    private fun HttpRequestBuilder.applySupabaseAuthHeaders(accessToken: String) {
        header("apikey", environment.supabaseAnonKey)
        header(HttpHeaders.Authorization, "Bearer $accessToken")
        header(HttpHeaders.Accept, "application/json")
        header("X-Rhyvia-Platform", "android")
        header("X-Rhyvia-App-Version", appVersionName)
    }

    private suspend fun <T> executeNetwork(
        label: String,
        block: suspend () -> ApiOutcome<T>,
    ): ApiOutcome<T> =
        try {
            block()
        } catch (e: IOException) {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = e.message ?: "Network unavailable while sending $label.",
                    retryable = true,
                ),
            )
        }

    private fun <T> decodeSingleRow(
        status: Int,
        raw: String,
        serializer: kotlinx.serialization.KSerializer<T>,
        label: String,
    ): ApiOutcome<T> {
        if (status !in 200..299) {
            return ApiOutcome.Failure(SupabaseErrorMapper.mapError(status, raw, label, json = json))
        }
        val rows = runCatching { json.decodeFromString(ListSerializer(serializer), raw) }.getOrNull()
        val first = rows?.firstOrNull()
        return if (first != null) {
            ApiOutcome.Success(first)
        } else {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Received malformed $label response.",
                    retryable = false,
                ),
            )
        }
    }

    private fun <T> decodeList(
        status: Int,
        raw: String,
        serializer: kotlinx.serialization.KSerializer<T>,
        label: String,
    ): ApiOutcome<List<T>> {
        if (status !in 200..299) {
            return ApiOutcome.Failure(SupabaseErrorMapper.mapError(status, raw, label, json = json))
        }
        val rows = runCatching { json.decodeFromString(ListSerializer(serializer), raw) }.getOrNull()
        return if (rows != null) {
            ApiOutcome.Success(rows)
        } else {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Received malformed $label response.",
                    retryable = false,
                ),
            )
        }
    }

    private fun unconfiguredError(): ApiOutcome.Failure =
        ApiOutcome.Failure(
            AppError(
                code = CanonicalErrorCode.UNAVAILABLE,
                message = "Supabase backend is not configured in this build.",
                retryable = false,
            ),
        )

    private fun validationError(message: String): ApiOutcome.Failure =
        ApiOutcome.Failure(AppError(code = CanonicalErrorCode.VALIDATION_ERROR, message = message, retryable = false))
}
