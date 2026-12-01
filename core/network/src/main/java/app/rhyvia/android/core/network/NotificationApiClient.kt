package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.NotificationItem
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.model.PushProvider
import app.rhyvia.android.core.model.PushTokenRegistrationRequest
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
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

interface NotificationRemoteDataSource {
    suspend fun registerPushToken(
        accessToken: String,
        request: PushTokenRegistrationRequest,
    ): ApiOutcome<String>

    suspend fun unregisterPushToken(
        accessToken: String,
        provider: PushProvider,
        token: String,
    ): ApiOutcome<Unit>

    suspend fun fetchNotifications(
        accessToken: String,
        limit: Int = 25,
        offset: Int = 0,
        unreadOnly: Boolean = false,
    ): ApiOutcome<List<NotificationItem>>

    suspend fun markNotificationRead(
        accessToken: String,
        notificationId: String,
        readAtIso: String,
    ): ApiOutcome<Unit>

    suspend fun markAllNotificationsRead(accessToken: String): ApiOutcome<Int>

    suspend fun fetchNotificationPreferences(
        accessToken: String,
        userId: String,
    ): ApiOutcome<NotificationPreferences>

    suspend fun upsertNotificationPreferences(
        accessToken: String,
        preferences: NotificationPreferences,
    ): ApiOutcome<NotificationPreferences>
}

@Serializable
private data class RegisterPushTokenRpcBody(
    @SerialName("p_platform") val platform: String,
    @SerialName("p_provider") val provider: String,
    @SerialName("p_environment") val environment: String,
    @SerialName("p_token") val token: String,
    @SerialName("p_device_id_hash") val deviceIdHash: String,
    @SerialName("p_app_version") val appVersion: String,
)

@Serializable
private data class MarkReadPatchBody(
    @SerialName("read_at") val readAt: String,
)

@Serializable
private data class UpsertNotificationPreferencesBody(
    @SerialName("user_id") val userId: String,
    @SerialName("push_enabled") val pushEnabled: Boolean,
    @SerialName("forum_replies") val forumReplies: Boolean,
    @SerialName("forum_mentions") val forumMentions: Boolean,
    @SerialName("venue_updates") val venueUpdates: Boolean,
    @SerialName("report_updates") val reportUpdates: Boolean,
)

class NotificationApiClient(
    private val httpClient: HttpClient,
    private val environment: RhyviaEnvironment,
    private val appVersionName: String,
    private val json: Json = MetaApiClient.DefaultJson,
) : NotificationRemoteDataSource {
    override suspend fun registerPushToken(
        accessToken: String,
        request: PushTokenRegistrationRequest,
    ): ApiOutcome<String> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        val validationError = request.validate()
        if (validationError != null) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.VALIDATION_ERROR, validationError, false))
        }
        val body =
            RegisterPushTokenRpcBody(
                platform = request.platform.wireValue,
                provider = request.provider.wireValue,
                environment = request.environment.wireValue,
                token = request.token.trim(),
                deviceIdHash = request.deviceIdHash.trim(),
                appVersion = request.appVersion.trim(),
            )
        return executeNetwork("push token registration") {
            val resp =
                httpClient.post(environment.supabaseRpcUrl("register_push_token")) {
                    applySupabaseAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(body))
                }
            val raw: String = resp.body()
            if (!resp.status.isSuccess()) {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(resp.status.value, raw, "push token", json = json))
            } else {
                ApiOutcome.Success(raw.trim().removeSurrounding("\""))
            }
        }
    }

    override suspend fun unregisterPushToken(
        accessToken: String,
        provider: PushProvider,
        token: String,
    ): ApiOutcome<Unit> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        if (token.isBlank()) return ApiOutcome.Success(Unit)
        return executeNetwork("push token cleanup") {
            val resp =
                httpClient.delete(environment.supabaseRestTableUrl("device_push_tokens")) {
                    applySupabaseAuthHeaders(accessToken)
                    parameter("provider", "eq.${provider.wireValue}")
                    parameter("token", "eq.${token.trim()}")
                }
            if (!resp.status.isSuccess()) {
                val raw: String = resp.body()
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(resp.status.value, raw, "push token", json = json))
            } else {
                ApiOutcome.Success(Unit)
            }
        }
    }

    override suspend fun fetchNotifications(
        accessToken: String,
        limit: Int,
        offset: Int,
        unreadOnly: Boolean,
    ): ApiOutcome<List<NotificationItem>> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        return executeNetwork("notifications") {
            val resp =
                httpClient.get(environment.supabaseRestTableUrl("notifications")) {
                    applySupabaseAuthHeaders(accessToken)
                    parameter("order", "created_at.desc,id.desc")
                    parameter("limit", limit.coerceIn(1, 50).toString())
                    parameter("offset", offset.coerceAtLeast(0).toString())
                    if (unreadOnly) parameter("read_at", "is.null")
                }
            val raw: String = resp.body()
            if (!resp.status.isSuccess()) {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(resp.status.value, raw, "notifications", json = json))
            } else {
                val list =
                    runCatching {
                        json.decodeFromString(ListSerializer(NotificationItem.serializer()), raw)
                    }.getOrNull()
                if (list != null) {
                    ApiOutcome.Success(list)
                } else {
                    val err = AppError(CanonicalErrorCode.UNAVAILABLE, "Malformed notifications payload.", false)
                    ApiOutcome.Failure(err)
                }
            }
        }
    }

    override suspend fun markNotificationRead(
        accessToken: String,
        notificationId: String,
        readAtIso: String,
    ): ApiOutcome<Unit> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        return executeNetwork("mark notification read") {
            val resp =
                httpClient.patch(environment.supabaseRestTableUrl("notifications")) {
                    applySupabaseAuthHeaders(accessToken)
                    parameter("id", "eq.${notificationId.trim()}")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(MarkReadPatchBody(readAt = readAtIso)))
                }
            if (!resp.status.isSuccess()) {
                val raw: String = resp.body()
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(resp.status.value, raw, "notification", json = json))
            } else {
                ApiOutcome.Success(Unit)
            }
        }
    }

    override suspend fun markAllNotificationsRead(accessToken: String): ApiOutcome<Int> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        return executeNetwork("mark all notifications read") {
            val resp =
                httpClient.post(environment.supabaseRpcUrl("mark_all_notifications_read")) {
                    applySupabaseAuthHeaders(accessToken)
                    contentType(ContentType.Application.Json)
                    setBody("{}")
                }
            val raw: String = resp.body()
            if (!resp.status.isSuccess()) {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(resp.status.value, raw, "notifications", json = json))
            } else {
                ApiOutcome.Success(raw.trim().toIntOrNull() ?: 0)
            }
        }
    }

    override suspend fun fetchNotificationPreferences(
        accessToken: String,
        userId: String,
    ): ApiOutcome<NotificationPreferences> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        return executeNetwork("notification preferences") {
            val resp =
                httpClient.get(environment.supabaseRestTableUrl("notification_preferences")) {
                    applySupabaseAuthHeaders(accessToken)
                    parameter("user_id", "eq.${userId.trim()}")
                    parameter("limit", "1")
                }
            val raw: String = resp.body()
            if (!resp.status.isSuccess()) {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(resp.status.value, raw, "preferences", json = json))
            } else {
                val list =
                    runCatching {
                        json.decodeFromString(ListSerializer(NotificationPreferences.serializer()), raw)
                    }.getOrNull()
                if (list != null) {
                    ApiOutcome.Success(list.firstOrNull() ?: NotificationPreferences(userId = userId.trim()))
                } else {
                    val err = AppError(CanonicalErrorCode.UNAVAILABLE, "Malformed preferences payload.", false)
                    ApiOutcome.Failure(err)
                }
            }
        }
    }

    override suspend fun upsertNotificationPreferences(
        accessToken: String,
        preferences: NotificationPreferences,
    ): ApiOutcome<NotificationPreferences> {
        if (!environment.isSupabaseConfigured) return unconfiguredError()
        val payload =
            UpsertNotificationPreferencesBody(
                userId = preferences.userId.trim(),
                pushEnabled = preferences.pushEnabled,
                forumReplies = preferences.forumReplies,
                forumMentions = preferences.forumMentions,
                venueUpdates = preferences.venueUpdates,
                reportUpdates = preferences.reportUpdates,
            )
        return executeNetwork("notification preferences") {
            val resp =
                httpClient.post(environment.supabaseRestTableUrl("notification_preferences")) {
                    applySupabaseAuthHeaders(accessToken)
                    parameter("on_conflict", "user_id")
                    header("Prefer", "resolution=merge-duplicates,return=representation")
                    contentType(ContentType.Application.Json)
                    setBody(json.encodeToString(payload))
                }
            val raw: String = resp.body()
            if (!resp.status.isSuccess()) {
                ApiOutcome.Failure(SupabaseErrorMapper.mapError(resp.status.value, raw, "preferences", json = json))
            } else {
                val list =
                    runCatching {
                        json.decodeFromString(ListSerializer(NotificationPreferences.serializer()), raw)
                    }.getOrNull()
                ApiOutcome.Success(list?.firstOrNull() ?: preferences)
            }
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
                    message = e.message ?: "Network unavailable while updating $label.",
                    retryable = true,
                ),
            )
        }

    private fun unconfiguredError(): ApiOutcome.Failure =
        ApiOutcome.Failure(
            AppError(
                code = CanonicalErrorCode.UNAVAILABLE,
                message = "Supabase backend is not configured in this build.",
                retryable = false,
            ),
        )
}
