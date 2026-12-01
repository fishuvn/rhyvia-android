package app.rhyvia.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.security.MessageDigest

@Serializable
enum class NotificationEventType(
    val wireValue: String,
    val label: String,
) {
    @SerialName("forum_reply")
    FORUM_REPLY("forum_reply", "Forum reply"),

    @SerialName("forum_mention")
    FORUM_MENTION("forum_mention", "Forum mention"),

    @SerialName("venue_request_approved")
    VENUE_REQUEST_APPROVED("venue_request_approved", "Venue approved"),

    @SerialName("venue_request_rejected")
    VENUE_REQUEST_REJECTED("venue_request_rejected", "Venue reviewed"),

    @SerialName("problem_report_updated")
    PROBLEM_REPORT_UPDATED("problem_report_updated", "Report updated"),

    @SerialName("account_security")
    ACCOUNT_SECURITY("account_security", "Account security"),
    ;

    fun channel(): NotificationChannel =
        when (this) {
            ACCOUNT_SECURITY -> NotificationChannel.SECURITY
            FORUM_REPLY, FORUM_MENTION -> NotificationChannel.FORUM
            VENUE_REQUEST_APPROVED, VENUE_REQUEST_REJECTED, PROBLEM_REPORT_UPDATED -> NotificationChannel.VENUES
        }
}

enum class NotificationChannel(
    val id: String,
    val displayName: String,
    val description: String,
) {
    FORUM(
        id = "forum",
        displayName = "Forum replies & mentions",
        description = "Replies to your threads and @mentions in community discussions.",
    ),
    VENUES(
        id = "venues",
        displayName = "Venues & problem reports",
        description = "Updates to your venue change requests and cabinet problem reports.",
    ),
    SECURITY(
        id = "security",
        displayName = "Account security",
        description = "Important account status and permission notices.",
    ),
}

@Serializable
data class NotificationItem(
    val id: String,
    @SerialName("recipient_id") val recipientId: String,
    @SerialName("actor_id") val actorId: String? = null,
    val type: NotificationEventType,
    val title: String,
    val body: String,
    @SerialName("deep_link_path") val deepLinkPath: String,
    @SerialName("entity_type") val entityType: String? = null,
    @SerialName("entity_id") val entityId: String? = null,
    @SerialName("dedupe_key") val dedupeKey: String? = null,
    @SerialName("read_at") val readAt: String? = null,
    @SerialName("created_at") val createdAt: String,
) {
    val isUnread: Boolean
        get() = readAt.isNullOrBlank()
}

/**
 * Exact verified columns of `public.notification_preferences`.
 * `account_security` notifications are server-enforced mandatory and have no opt-out column.
 */
@Serializable
data class NotificationPreferences(
    @SerialName("user_id") val userId: String,
    @SerialName("push_enabled") val pushEnabled: Boolean = true,
    @SerialName("forum_replies") val forumReplies: Boolean = true,
    @SerialName("forum_mentions") val forumMentions: Boolean = true,
    @SerialName("venue_updates") val venueUpdates: Boolean = true,
    @SerialName("report_updates") val reportUpdates: Boolean = true,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
enum class PushPlatform(
    val wireValue: String,
) {
    @SerialName("android")
    ANDROID("android"),

    @SerialName("ios")
    IOS("ios"),
}

@Serializable
enum class PushProvider(
    val wireValue: String,
) {
    @SerialName("fcm")
    FCM("fcm"),

    @SerialName("apns")
    APNS("apns"),
}

@Serializable
enum class PushEnvironment(
    val wireValue: String,
) {
    @SerialName("sandbox")
    SANDBOX("sandbox"),

    @SerialName("production")
    PRODUCTION("production"),
}

enum class PushPermissionStatus {
    NOT_DETERMINED,
    GRANTED,
    DENIED,
    UNAVAILABLE,
}

data class PushTokenRegistrationRequest(
    val platform: PushPlatform,
    val provider: PushProvider,
    val environment: PushEnvironment,
    val token: String,
    val deviceIdHash: String,
    val appVersion: String,
) {
    fun validate(): String? {
        val cleanToken = token.trim()
        val cleanHash = deviceIdHash.trim()
        val cleanVersion = appVersion.trim()
        val validPairing =
            (platform == PushPlatform.ANDROID && provider == PushProvider.FCM) ||
                (platform == PushPlatform.IOS && provider == PushProvider.APNS)
        return when {
            !validPairing -> "Push platform and provider pairing is invalid."
            cleanToken.length !in 32..4096 -> "Push token length must be between 32 and 4096 characters."
            cleanHash.length !in 16..128 -> "Device identifier hash must be between 16 and 128 characters."
            cleanVersion.length !in 1..32 -> "App version must be between 1 and 32 characters."
            else -> null
        }
    }
}

object PushTokenSecurity {
    /**
     * Computes lowercase SHA-256 hex of an app-scoped installation identifier.
     * Never pass raw hardware identifiers (ANDROID_ID, IMEI, MAC, serial).
     */
    fun sha256Hex(rawInstallationId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(rawInstallationId.trim().toByteArray(Charsets.UTF_8))
        return digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    /**
     * Redacts a push token for diagnostic strings so raw tokens are never logged.
     */
    fun redactTokenForLogs(token: String?): String =
        if (token.isNullOrBlank()) "<none>" else "<redacted:${token.length}ch>"
}
