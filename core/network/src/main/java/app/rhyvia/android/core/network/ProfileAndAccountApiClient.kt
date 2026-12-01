package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AccountDeletionContract
import app.rhyvia.android.core.model.AccountDeletionResult
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.model.UserProfile
import app.rhyvia.android.core.model.UuidValidator
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.coroutines.cancellation.CancellationException

interface ProfileRemoteDataSource {
    suspend fun fetchMyProfile(
        accessToken: String,
        userId: String,
    ): ApiOutcome<UserProfile>

    suspend fun updateMyProfile(
        accessToken: String,
        userId: String,
        draft: ProfileEditDraft,
    ): ApiOutcome<UserProfile>
}

interface AccountLifecycleRemoteDataSource {
    suspend fun deleteAccount(
        accessToken: String,
        confirmation: String,
    ): ApiOutcome<AccountDeletionResult>
}

class ProfileAndAccountApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersion: String,
    private val json: Json = MetaApiClient.DefaultJson,
) : ProfileRemoteDataSource,
    AccountLifecycleRemoteDataSource {
    override suspend fun fetchMyProfile(
        accessToken: String,
        userId: String,
    ): ApiOutcome<UserProfile> {
        if (!UuidValidator.isValid(userId)) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid user ID.", false))
        }
        if (!environment.isSupabaseConfigured) return unconfigured()
        return runSafe("Could not load profile.") {
            val response =
                httpClient.get(environment.supabaseRestTableUrl("profiles")) {
                    applyAuthHeaders(accessToken)
                    parameter("select", PROFILE_SELECT)
                    parameter("id", "eq.$userId")
                    parameter("limit", "1")
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                val profile = json.decodeFromString<List<UserProfile>>(text).firstOrNull()
                if (profile != null) {
                    ApiOutcome.Success(profile)
                } else {
                    ApiOutcome.Failure(AppError(CanonicalErrorCode.NOT_FOUND, "Profile not found.", false))
                }
            } else {
                ApiOutcome.Failure(SupabaseErrorMapper.fromResponse(response.status.value, text, "profile"))
            }
        }
    }

    override suspend fun updateMyProfile(
        accessToken: String,
        userId: String,
        draft: ProfileEditDraft,
    ): ApiOutcome<UserProfile> {
        val preflight =
            when {
                draft.validate() != null ->
                    ApiOutcome.Failure(
                        AppError(CanonicalErrorCode.VALIDATION_ERROR, draft.validate().orEmpty(), false),
                    )
                !UuidValidator.isValid(userId) ->
                    ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid user ID.", false))
                !environment.isSupabaseConfigured -> unconfigured()
                else -> null
            }
        if (preflight != null) return preflight
        val norm = draft.normalized()
        // Strictly excludes privileged columns (role, is_banned) enforced by RLS `profiles_update_own`.
        val payload =
            ProfileUpdatePayload(
                username = norm.username,
                displayName = norm.displayName.ifEmpty { null },
                bio = norm.bio.ifEmpty { null },
                homeCountry = norm.homeCountry.ifEmpty { null },
            )
        return runSafe("Could not save profile changes.") {
            val response =
                httpClient.patch(environment.supabaseRestTableUrl("profiles")) {
                    applyAuthHeaders(accessToken)
                    header("Prefer", "return=representation")
                    parameter("id", "eq.$userId")
                    parameter("select", PROFILE_SELECT)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(payload))
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                val updated = json.decodeFromString<List<UserProfile>>(text).firstOrNull()
                if (updated != null) {
                    ApiOutcome.Success(updated)
                } else {
                    ApiOutcome.Failure(
                        AppError(CanonicalErrorCode.FORBIDDEN, "Profile update was not permitted.", false),
                    )
                }
            } else {
                ApiOutcome.Failure(SupabaseErrorMapper.fromResponse(response.status.value, text, "update profile"))
            }
        }
    }

    override suspend fun deleteAccount(
        accessToken: String,
        confirmation: String,
    ): ApiOutcome<AccountDeletionResult> {
        if (!AccountDeletionContract.isConfirmationValid(confirmation)) {
            return ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.VALIDATION_ERROR,
                    message = "Type DELETE to confirm permanent account deletion.",
                    retryable = false,
                ),
            )
        }
        if (!environment.isSupabaseConfigured) return unconfigured()
        val body = AccountDeleteRequestPayload(confirmation = AccountDeletionContract.CONFIRMATION_TOKEN)
        return runSafe("Could not reach account deletion service.") {
            val response =
                httpClient.post(environment.supabaseFunctionUrl(AccountDeletionContract.EDGE_FUNCTION_NAME)) {
                    applyAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(body))
                }
            val text = response.bodyAsText()
            if (response.status.value in 200..299) {
                ApiOutcome.Success(json.decodeFromString<AccountDeletionResult>(text))
            } else {
                ApiOutcome.Failure(mapAccountDeleteError(response.status.value, text))
            }
        }
    }

    private fun mapAccountDeleteError(
        httpStatus: Int,
        rawBody: String,
    ): AppError {
        val parsed = runCatching { json.decodeFromString<EdgeFunctionErrorDto>(rawBody) }.getOrNull()
        val code = parsed?.error?.uppercase().orEmpty()
        val message = parsed?.message
        return when {
            code == "SOLE_ADMIN_BLOCKED" ->
                AppError(
                    code = CanonicalErrorCode.CONFLICT,
                    message = message ?: "Assign another active admin before deleting this admin account.",
                    retryable = false,
                )
            code == "PARTIAL_STORAGE_CLEANUP" ->
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = message ?: "Uploaded media cleanup did not finish. Please retry deletion.",
                    retryable = true,
                )
            httpStatus == 404 || code == "NOT_FOUND" ->
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Account deletion service is not yet enabled on this server.",
                    retryable = true,
                )
            httpStatus == 401 || code == "UNAUTHENTICATED" ->
                AppError(
                    code = CanonicalErrorCode.UNAUTHENTICATED,
                    message = message ?: "Sign in again before deleting your account.",
                    retryable = false,
                )
            httpStatus == 400 || code == "VALIDATION_ERROR" ->
                AppError(
                    code = CanonicalErrorCode.VALIDATION_ERROR,
                    message = message ?: "Explicit DELETE confirmation is required.",
                    retryable = false,
                )
            else -> SupabaseErrorMapper.fromResponse(httpStatus, rawBody, "account deletion")
        }
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyAuthHeaders(accessToken: String) {
        header("apikey", environment.supabaseAnonKey)
        header(HttpHeaders.Authorization, "Bearer $accessToken")
        header(HttpHeaders.Accept, "application/json")
        header("X-Rhyvia-Platform", "android")
        header("X-Rhyvia-App-Version", appVersion)
    }

    private fun unconfigured(): ApiOutcome.Failure =
        ApiOutcome.Failure(
            AppError(CanonicalErrorCode.UNCONFIGURED, "Supabase backend is not configured.", false),
        )

    private suspend fun <T> runSafe(
        fallbackMessage: String,
        block: suspend () -> ApiOutcome<T>,
    ): ApiOutcome<T> =
        try {
            block()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, fallbackMessage, true))
        }

    companion object {
        private const val PROFILE_SELECT =
            "id,username,display_name,avatar_url,bio,home_country,role,is_banned,created_at,updated_at"
    }
}

@Serializable
private data class ProfileUpdatePayload(
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    val bio: String? = null,
    @SerialName("home_country") val homeCountry: String? = null,
)

@Serializable
private data class AccountDeleteRequestPayload(
    val confirmation: String,
)

@Serializable
private data class EdgeFunctionErrorDto(
    val error: String? = null,
    val message: String? = null,
    val retryable: Boolean? = null,
)
