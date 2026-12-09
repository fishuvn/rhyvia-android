package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AccountDeletionContract
import app.rhyvia.android.core.model.AccountDeletionResult
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.model.StorageCleanupCounts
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
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "profile"))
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
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(response.status.value, text, "update profile"))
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
                parseAccountDeleteSuccess(text)
            } else {
                ApiOutcome.Failure(mapAccountDeleteError(response.status.value, text))
            }
        }
    }

    private fun parseAccountDeleteSuccess(rawBody: String): ApiOutcome<AccountDeletionResult> {
        val parsed = runCatching { json.decodeFromString<AccountDeletionResponseDto>(rawBody) }.getOrNull()
        return if (parsed?.deleted == true) {
            ApiOutcome.Success(
                AccountDeletionResult(
                    deleted = true,
                    idempotent = parsed.idempotent,
                    storageRemoved = parsed.storageRemoved,
                ),
            )
        } else {
            ApiOutcome.Failure(
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Account deletion could not be verified. Please retry.",
                    retryable = true,
                ),
            )
        }
    }

    private fun mapAccountDeleteError(
        httpStatus: Int,
        rawBody: String,
    ): AppError {
        val parsed = runCatching { json.decodeFromString<EdgeFunctionErrorDto>(rawBody) }.getOrNull()
        val code = (parsed?.error ?: parsed?.code).orEmpty().trim().uppercase()
        val message = parsed?.message?.trim()?.takeIf { it.isNotEmpty() }
        val serverRetryable = parsed?.retryable
        return mapKnownAccountDeleteCode(code, message, serverRetryable)
            ?: mapAccountDeleteHttpFallback(httpStatus, code, message, serverRetryable, rawBody)
    }

    private fun mapKnownAccountDeleteCode(
        code: String,
        message: String?,
        serverRetryable: Boolean?,
    ): AppError? {
        val spec = ACCOUNT_DELETE_ERROR_SPECS[code] ?: return null
        return AppError(
            code = spec.canonicalCode,
            message = message ?: spec.defaultMessage,
            retryable = serverRetryable ?: spec.defaultRetryable,
        )
    }

    private fun mapAccountDeleteHttpFallback(
        httpStatus: Int,
        code: String,
        message: String?,
        serverRetryable: Boolean?,
        rawBody: String,
    ): AppError =
        when {
            httpStatus == 404 || code == "NOT_FOUND" ->
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Account deletion service is not yet enabled on this server.",
                    retryable = serverRetryable ?: true,
                )
            httpStatus == 401 || code == "UNAUTHENTICATED" ->
                AppError(
                    code = CanonicalErrorCode.UNAUTHENTICATED,
                    message = message ?: "Sign in again before deleting your account.",
                    retryable = serverRetryable ?: false,
                )
            httpStatus == 400 || code == "VALIDATION_ERROR" ->
                AppError(
                    code = CanonicalErrorCode.VALIDATION_ERROR,
                    message = message ?: "Explicit DELETE confirmation is required.",
                    retryable = serverRetryable ?: false,
                )
            else -> SupabaseErrorMapper.mapError(httpStatus, rawBody, "account deletion")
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
            AppError(CanonicalErrorCode.UNAVAILABLE, "Supabase backend is not configured.", false),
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

    private data class AccountDeleteErrorSpec(
        val canonicalCode: CanonicalErrorCode,
        val defaultMessage: String,
        val defaultRetryable: Boolean,
    )

    companion object {
        private const val PROFILE_SELECT =
            "id,username,display_name,avatar_url,bio,home_country,role,is_banned,created_at,updated_at"
        private val ACCOUNT_DELETE_ERROR_SPECS =
            mapOf(
                "SOLE_ADMIN_BLOCKED" to
                    AccountDeleteErrorSpec(
                        canonicalCode = CanonicalErrorCode.CONFLICT,
                        defaultMessage = "Assign another active admin before deleting this admin account.",
                        defaultRetryable = false,
                    ),
                "ACCOUNT_DELETION_IN_PROGRESS" to
                    AccountDeleteErrorSpec(
                        canonicalCode = CanonicalErrorCode.CONFLICT,
                        defaultMessage = "Account deletion is already in progress. Please wait and try again.",
                        defaultRetryable = true,
                    ),
                "ACCOUNT_DELETION_CONFLICT" to
                    AccountDeleteErrorSpec(
                        canonicalCode = CanonicalErrorCode.CONFLICT,
                        defaultMessage = "Account deletion could not be finalized. Please retry.",
                        defaultRetryable = true,
                    ),
                "STAGING_ACCOUNT_ACTION_BLOCKED" to
                    AccountDeleteErrorSpec(
                        canonicalCode = CanonicalErrorCode.FORBIDDEN,
                        defaultMessage = "Account deletion is blocked on this staging environment.",
                        defaultRetryable = false,
                    ),
                "PARTIAL_STORAGE_CLEANUP" to
                    AccountDeleteErrorSpec(
                        canonicalCode = CanonicalErrorCode.UNAVAILABLE,
                        defaultMessage = "Uploaded media cleanup did not finish. Please retry deletion.",
                        defaultRetryable = true,
                    ),
                "UNCONFIGURED" to
                    AccountDeleteErrorSpec(
                        canonicalCode = CanonicalErrorCode.UNAVAILABLE,
                        defaultMessage = "Account deletion service is not configured on this server.",
                        defaultRetryable = false,
                    ),
                "INTERNAL_ERROR" to
                    AccountDeleteErrorSpec(
                        canonicalCode = CanonicalErrorCode.UNAVAILABLE,
                        defaultMessage = "Account deletion failed temporarily. Please retry.",
                        defaultRetryable = true,
                    ),
            )
    }
}

@Serializable
private data class ProfileUpdatePayload(
    val username: String,
    @SerialName("display_name") val displayName: String?,
    val bio: String?,
    @SerialName("home_country") val homeCountry: String?,
)

@Serializable
private data class AccountDeleteRequestPayload(
    val confirmation: String,
)

@Serializable
private data class AccountDeletionResponseDto(
    val deleted: Boolean? = null,
    val idempotent: Boolean = false,
    val storageRemoved: StorageCleanupCounts = StorageCleanupCounts(),
)

@Serializable
private data class EdgeFunctionErrorDto(
    val code: String? = null,
    val error: String? = null,
    val message: String? = null,
    val retryable: Boolean? = null,
)
