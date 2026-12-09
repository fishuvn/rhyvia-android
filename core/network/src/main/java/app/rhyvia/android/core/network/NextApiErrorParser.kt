package app.rhyvia.android.core.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

internal data class ParsedNextApiError(
    val code: String? = null,
    val message: String? = null,
    val retryable: Boolean? = null,
)

/**
 * Parses both flat RHYVIA API error envelopes (`{ code?, error?, message?, retryable? }`)
 * and nested Next.js maintenance-mode 503 envelopes
 * (`{ error: { code: "MAINTENANCE_MODE", message, retryable }, maintenance: { active, message } }`).
 */
internal object NextApiErrorParser {
    fun parse(
        rawBody: String,
        json: Json = MetaApiClient.DefaultJson,
    ): ParsedNextApiError? {
        val root = runCatching { json.parseToJsonElement(rawBody) as? JsonObject }.getOrNull() ?: return null
        val nestedError = root["error"] as? JsonObject
        val maintenance = root["maintenance"] as? JsonObject
        val code =
            stringValue(root["code"])
                ?: stringValue(nestedError?.get("code"))
        val message =
            stringValue(nestedError?.get("message"))
                ?: stringValue(maintenance?.get("message"))
                ?: stringValue(root["message"])
                ?: stringValue(root["error"])
        val retryable =
            boolValue(nestedError?.get("retryable"))
                ?: boolValue(root["retryable"])
        return ParsedNextApiError(
            code = code,
            message = message,
            retryable = retryable,
        )
    }

    private fun stringValue(element: JsonElement?): String? =
        (element as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.take(MAX_ERROR_MESSAGE_LENGTH)

    private fun boolValue(element: JsonElement?): Boolean? =
        (element as? JsonPrimitive)
            ?.takeIf { !it.isString }
            ?.booleanOrNull

    private const val MAX_ERROR_MESSAGE_LENGTH = 500
}
