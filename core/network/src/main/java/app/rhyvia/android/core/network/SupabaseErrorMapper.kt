package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PostgrestErrorEnvelope(
    val code: String? = null,
    val message: String? = null,
    val details: String? = null,
    val hint: String? = null,
    val error: String? = null,
)

/**
 * Maps Supabase PostgREST / PostgreSQL SQLSTATE errors into canonical `AppError` values.
 * Parity-tested against `m4-deeplink-and-error-golden.v1.json`.
 */
object SupabaseErrorMapper {
    private const val COOLDOWN_RETRY_SECONDS = 900

    fun mapError(
        httpStatus: Int,
        rawBody: String,
        fallbackLabel: String,
        retryAfterSeconds: Int? = null,
        json: Json = MetaApiClient.DefaultJson,
    ): AppError {
        val env = runCatching { json.decodeFromString(PostgrestErrorEnvelope.serializer(), rawBody) }.getOrNull()
        return mapStructured(
            httpStatus = httpStatus,
            pgCode = env?.code,
            rawMessage = env?.message ?: env?.error,
            fallbackLabel = fallbackLabel,
            retryAfterSeconds = retryAfterSeconds,
        )
    }

    fun mapStructured(
        httpStatus: Int,
        pgCode: String?,
        rawMessage: String?,
        fallbackLabel: String,
        retryAfterSeconds: Int? = null,
    ): AppError {
        val msg = rawMessage?.trim().orEmpty()
        val upper = msg.uppercase()
        val domainError = mapDomainSignal(pgCode, upper, retryAfterSeconds)
        return domainError ?: mapHttpFallback(httpStatus, msg, fallbackLabel, retryAfterSeconds)
    }

    private fun mapDomainSignal(
        pgCode: String?,
        upperMessage: String,
        retryAfterSeconds: Int?,
    ): AppError? =
        mapAuthAndThrottleSignal(pgCode, upperMessage, retryAfterSeconds)
            ?: mapConstraintAndAccessSignal(pgCode, upperMessage)

    private fun mapAuthAndThrottleSignal(
        pgCode: String?,
        upperMessage: String,
        retryAfterSeconds: Int?,
    ): AppError? =
        when {
            pgCode?.equals("UPLOAD_EXPIRED", ignoreCase = true) == true ||
                upperMessage.contains("UPLOAD_EXPIRED") ->
                AppError(
                    code = CanonicalErrorCode.UPLOAD_EXPIRED,
                    message = "Upload authorization has expired. Request a new upload authorization.",
                    retryable = true,
                )
            upperMessage.contains("UNAUTHENTICATED") ->
                AppError(
                    code = CanonicalErrorCode.UNAUTHENTICATED,
                    message = "Sign in to continue.",
                    retryable = false,
                )
            upperMessage.contains("SUSPENDED") ->
                AppError(
                    code = CanonicalErrorCode.SUSPENDED,
                    message = "Your account is currently suspended from community writes.",
                    retryable = false,
                )
            upperMessage.contains("COOLDOWN_ACTIVE") ->
                AppError(
                    code = CanonicalErrorCode.RATE_LIMITED,
                    message = "You recently confirmed this cabinet. Please wait 15 minutes before confirming again.",
                    retryable = false,
                    retryAfterSeconds = COOLDOWN_RETRY_SECONDS,
                )
            upperMessage.contains("RATE_LIMITED") ->
                AppError(
                    code = CanonicalErrorCode.RATE_LIMITED,
                    message = "Too many requests. Please wait a moment and try again.",
                    retryable = true,
                    retryAfterSeconds = retryAfterSeconds ?: 60,
                )
            else -> null
        }

    private fun mapConstraintAndAccessSignal(
        pgCode: String?,
        upperMessage: String,
    ): AppError? =
        when {
            pgCode == "23505" ->
                AppError(
                    code = CanonicalErrorCode.CONFLICT,
                    message = "This submission was already received.",
                    retryable = false,
                )
            upperMessage.contains("STALE_REVISION") ->
                AppError(
                    code = CanonicalErrorCode.CONFLICT,
                    message = "Venue changed since this request was submitted. Review latest state or Force Apply.",
                    retryable = false,
                )
            upperMessage.contains("ALREADY_REVIEWED") ->
                AppError(
                    code = CanonicalErrorCode.CONFLICT,
                    message = "This item has already been reviewed by another moderator.",
                    retryable = false,
                )
            pgCode == "42501" ||
                upperMessage.contains("FORBIDDEN") ||
                upperMessage.contains("CANNOT_BAN_SELF") ->
                AppError(
                    code = CanonicalErrorCode.FORBIDDEN,
                    message = "You do not have permission for this action.",
                    retryable = false,
                )
            upperMessage.contains("REVIEW_NOTE_REQUIRED") ||
                upperMessage.contains("CABINET_VENUE_MISMATCH") ||
                upperMessage.contains("VALIDATION_ERROR") ||
                pgCode == "23514" ||
                pgCode == "22P02" ->
                AppError(
                    code = CanonicalErrorCode.VALIDATION_ERROR,
                    message = "Check the submitted fields and try again.",
                    retryable = false,
                )
            upperMessage.contains("NOT_FOUND") ->
                AppError(
                    code = CanonicalErrorCode.NOT_FOUND,
                    message = "The requested record could not be found.",
                    retryable = false,
                )
            else -> null
        }

    private fun mapHttpFallback(
        httpStatus: Int,
        msg: String,
        fallbackLabel: String,
        retryAfterSeconds: Int?,
    ): AppError =
        when (httpStatus) {
            401 ->
                AppError(
                    code = CanonicalErrorCode.UNAUTHENTICATED,
                    message = "Your session expired. Sign in again to continue.",
                    retryable = false,
                )
            403 ->
                AppError(
                    code = CanonicalErrorCode.FORBIDDEN,
                    message = "You do not have permission for this action.",
                    retryable = false,
                )
            404 ->
                AppError(
                    code = CanonicalErrorCode.NOT_FOUND,
                    message = "Could not find the requested $fallbackLabel.",
                    retryable = false,
                )
            409 ->
                AppError(
                    code = CanonicalErrorCode.CONFLICT,
                    message = "This submission was already received.",
                    retryable = false,
                )
            410 ->
                AppError(
                    code = CanonicalErrorCode.UPLOAD_EXPIRED,
                    message = msg.ifBlank { "Upload authorization has expired. Request a new upload authorization." },
                    retryable = true,
                )
            429 ->
                AppError(
                    code = CanonicalErrorCode.RATE_LIMITED,
                    message = "Too many requests. Please wait before trying again.",
                    retryable = true,
                    retryAfterSeconds = retryAfterSeconds ?: 60,
                )
            in 400..499 ->
                AppError(
                    code = CanonicalErrorCode.VALIDATION_ERROR,
                    message = msg.ifBlank { "Unable to process $fallbackLabel." },
                    retryable = false,
                )
            else ->
                AppError(
                    code = CanonicalErrorCode.UNAVAILABLE,
                    message = "Service temporarily unavailable while updating $fallbackLabel.",
                    retryable = true,
                )
        }
}
