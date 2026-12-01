package app.rhyvia.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class AbuseReportTargetType(
    val apiValue: String,
    val label: String,
) {
    @SerialName("thread")
    THREAD("thread", "Thread"),

    @SerialName("post")
    POST("post", "Reply"),

    @SerialName("problem_report")
    PROBLEM_REPORT("problem_report", "Problem Report"),
}

enum class AbuseReportReasonCategory(
    val apiValue: String,
    val label: String,
    val defaultSummary: String,
) {
    SPAM("spam", "Spam or advertising", "Spam or commercial promotion"),
    HARASSMENT("harassment", "Harassment", "Harassment or personal attack"),
    ABUSE("abuse", "Abusive content", "Abusive or harmful content"),
    MISINFORMATION("misinformation", "Misleading info", "Misleading arcade or venue info"),
    OTHER("other", "Other issue", ""),
    ;

    companion object {
        fun fromApiValue(value: String): AbuseReportReasonCategory =
            entries.firstOrNull { it.apiValue.equals(value.trim(), ignoreCase = true) } ?: OTHER
    }
}

@Serializable
enum class ContentFlagStatus(
    val apiValue: String,
    val label: String,
) {
    @SerialName("open")
    OPEN("open", "Open"),

    @SerialName("resolved")
    RESOLVED("resolved", "Resolved"),

    @SerialName("dismissed")
    DISMISSED("dismissed", "Dismissed"),
}

enum class ModerationAuditSource(
    val label: String,
) {
    VENUE_REVISION("Venue Revision"),
    VENUE_REQUEST_REVIEW("Venue Request"),
    CONTENT_FLAG_RESOLUTION("Abuse Flag"),
    PROBLEM_REPORT_RESOLUTION("Problem Report"),
}

data class AccountSafetyCapabilities(
    val isAuthenticated: Boolean = false,
    val role: String? = null,
    val isBanned: Boolean = false,
    val isOfflineStale: Boolean = false,
    val canWriteCommunity: Boolean = false,
    val canSubmitAbuseReport: Boolean = false,
    val canAccessModeration: Boolean = false,
    val canModerateForum: Boolean = false,
    val canReviewQueues: Boolean = false,
    val canReadModerationAudit: Boolean = false,
) {
    val restrictionBanner: String?
        get() =
            when {
                isBanned ->
                    "Your account is currently suspended. Browsing remains available in read-only mode, " +
                        "and community writes or moderation actions are disabled."
                isOfflineStale && (role == "moderator" || role == "admin") ->
                    "Account permissions could not be verified online. Privileged moderation actions " +
                        "remain disabled until reconnected."
                else -> null
            }
}

object AccountSafetyEvaluator {
    fun evaluate(
        isAuthenticated: Boolean,
        role: String?,
        isBanned: Boolean,
        isOfflineStale: Boolean,
    ): AccountSafetyCapabilities {
        val normalizedRole = role?.trim()?.lowercase()
        val canMutate = isAuthenticated && !isBanned && !isOfflineStale
        val isActiveStaff = canMutate && (normalizedRole == "moderator" || normalizedRole == "admin")
        return AccountSafetyCapabilities(
            isAuthenticated = isAuthenticated,
            role = normalizedRole,
            isBanned = isBanned,
            isOfflineStale = isOfflineStale,
            canWriteCommunity = canMutate,
            canSubmitAbuseReport = canMutate,
            canAccessModeration = isActiveStaff,
            canModerateForum = isActiveStaff,
            canReviewQueues = isActiveStaff,
            canReadModerationAudit = isActiveStaff,
        )
    }

    fun fromProfile(
        profile: UserProfile?,
        isAuthenticated: Boolean,
        isOfflineStale: Boolean = false,
    ): AccountSafetyCapabilities =
        evaluate(
            isAuthenticated = isAuthenticated && profile != null,
            role = profile?.role,
            isBanned = profile?.isBanned == true,
            isOfflineStale = isOfflineStale,
        )
}

data class AbuseReportDraft(
    val targetType: AbuseReportTargetType,
    val targetId: String,
    val targetAvailable: Boolean = true,
    val reasonCategory: AbuseReportReasonCategory = AbuseReportReasonCategory.SPAM,
    val detail: String = "",
) {
    fun buildReasonText(): String {
        val trimmedDetail = detail.trim()
        val prefix = reasonCategory.defaultSummary
        return when {
            reasonCategory == AbuseReportReasonCategory.OTHER -> trimmedDetail
            trimmedDetail.isEmpty() -> prefix
            else -> "$prefix: $trimmedDetail"
        }
    }

    fun validate(): String? {
        val combined = buildReasonText()
        return when {
            !targetAvailable -> "This item is no longer available to report."
            !UuidValidator.isValid(targetId) -> "Invalid report target."
            combined.length < MIN_REASON_LEN -> "Provide at least $MIN_REASON_LEN characters explaining the issue."
            combined.length > MAX_REASON_LEN -> "Report details must be at most $MAX_REASON_LEN characters."
            else -> null
        }
    }

    companion object {
        const val MIN_REASON_LEN = 3
        const val MAX_REASON_LEN = 500
    }
}

data class AbuseReportSubmissionResult(
    val flagId: String?,
    val alreadyReported: Boolean = false,
)

data class ForumThreadModerationPatch(
    val isPinned: Boolean? = null,
    val isLocked: Boolean? = null,
    val isHidden: Boolean? = null,
) {
    fun hasChanges(): Boolean = isPinned != null || isLocked != null || isHidden != null
}

data class ForumThreadModerationResult(
    val id: String,
    val isPinned: Boolean,
    val isLocked: Boolean,
    val isHidden: Boolean,
)

data class ForumPostModerationResult(
    val id: String,
    val isHidden: Boolean,
)

data class ModerationVenueRequestItem(
    val id: String,
    val requestType: VenueChangeRequestType,
    val venueId: String?,
    val venueName: String?,
    val venueCity: String?,
    val submitterUsername: String?,
    val reason: String,
    val status: VenueChangeRequestStatus,
    val reviewNote: String?,
    val createdAt: String,
    val reviewedAt: String? = null,
)

data class ModerationProblemReportItem(
    val id: String,
    val venueId: String,
    val venueName: String?,
    val cabinetId: String?,
    val cabinetLabel: String?,
    val cabinetCondition: String?,
    val reporterUsername: String?,
    val category: ProblemReportCategory,
    val severity: ProblemReportSeverity,
    val title: String,
    val description: String,
    val status: ProblemReportStatus,
    val resolutionNote: String?,
    val createdAt: String,
    val resolvedAt: String? = null,
)

data class ModerationContentFlagItem(
    val id: String,
    val targetType: AbuseReportTargetType,
    val targetId: String,
    val reporterUsername: String?,
    val reason: String,
    val status: ContentFlagStatus,
    val createdAt: String,
    val resolvedAt: String? = null,
)

data class ModerationAuditEntry(
    val id: String,
    val source: ModerationAuditSource,
    val actionLabel: String,
    val summary: String,
    val actorLabel: String,
    val occurredAt: String,
)

object ModerationTransitionValidator {
    const val MIN_REVIEW_NOTE_LEN = 3
    const val MAX_REVIEW_NOTE_LEN = 1000

    fun validateVenueRequestTransition(
        currentStatus: String,
        action: String,
        note: String,
    ): String? {
        if (!currentStatus.equals("pending", ignoreCase = true)) {
            return "This request has already been reviewed."
        }
        val trimmed = note.trim()
        if (trimmed.length > MAX_REVIEW_NOTE_LEN) {
            return "Review note must be at most $MAX_REVIEW_NOTE_LEN characters."
        }
        if (action.equals("reject", ignoreCase = true) && trimmed.length < MIN_REVIEW_NOTE_LEN) {
            return "Provide a rejection reason of at least $MIN_REVIEW_NOTE_LEN characters."
        }
        return null
    }

    fun validateProblemReportTransition(
        targetStatus: String,
        note: String,
    ): String? {
        val allowed = setOf("open", "acknowledged", "resolved", "dismissed")
        if (targetStatus.lowercase() !in allowed) {
            return "Unsupported problem report status."
        }
        if (note.trim().length > MAX_REVIEW_NOTE_LEN) {
            return "Resolution note must be at most $MAX_REVIEW_NOTE_LEN characters."
        }
        return null
    }

    fun validateContentFlagTransition(
        currentStatus: String,
        targetStatus: String,
    ): String? {
        if (!currentStatus.equals("open", ignoreCase = true)) {
            return "This abuse report has already been resolved."
        }
        val normalized = targetStatus.lowercase()
        if (normalized != "resolved" && normalized != "dismissed") {
            return "Unsupported content flag resolution status."
        }
        return null
    }

    fun isStaleRevisionConflict(error: AppError): Boolean =
        error.code == CanonicalErrorCode.CONFLICT &&
            error.message.contains("Force Apply", ignoreCase = true)
}
