package app.rhyvia.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class ForumCategory(
    val id: String,
    val slug: String,
    val name: String,
    val description: String = "",
    @SerialName("sort_order") val sortOrder: Int = 0,
)

object CanonicalForumCategories {
    val defaultCategories: List<ForumCategory> =
        listOf(
            ForumCategory(
                id = "00000000-0000-4000-8000-000000000001",
                slug = "general",
                name = "General Discussion",
                description = "Rhythm-game news, personal milestones, and community conversation.",
                sortOrder = 1,
            ),
            ForumCategory(
                id = "00000000-0000-4000-8000-000000000002",
                slug = "arcade-hunting",
                name = "Arcade Hunting & Travel",
                description = "Finding cabinets while traveling, regional tips, and recommendations.",
                sortOrder = 2,
            ),
            ForumCategory(
                id = "00000000-0000-4000-8000-000000000003",
                slug = "hardware-tech",
                name = "Hardware & Maintenance",
                description = "Buttons, touch rings, sensors, card notes, and cabinet care.",
                sortOrder = 3,
            ),
            ForumCategory(
                id = "00000000-0000-4000-8000-000000000004",
                slug = "events-meetups",
                name = "Events & Meetups",
                description = "Local tournaments, casual arcade sessions, and meetups.",
                sortOrder = 4,
            ),
            ForumCategory(
                id = "00000000-0000-4000-8000-000000000005",
                slug = "site-feedback",
                name = "Site Feedback",
                description = "Bug reports, map data suggestions, and feature ideas for RHYVIA.",
                sortOrder = 5,
            ),
        )
}

@Serializable
data class ForumAuthorSummary(
    val id: String? = null,
    val username: String = "deleted-user",
    @SerialName("display_name") val displayName: String? = null,
    val role: String = "user",
) {
    val displayLabel: String
        get() = displayName?.takeIf { it.isNotBlank() } ?: username

    companion object {
        val DELETED =
            ForumAuthorSummary(
                id = null,
                username = "deleted-user",
                displayName = "Deleted User",
                role = "user",
            )
    }
}

enum class ForumSortOption(
    val label: String,
    val orderClause: String,
) {
    LATEST("Latest Activity", "is_pinned.desc,last_activity_at.desc"),
    NEWEST("Newest", "is_pinned.desc,created_at.desc"),
    MOST_DISCUSSED("Most Replies", "is_pinned.desc,reply_count.desc,last_activity_at.desc"),
}

@Serializable
data class ForumThreadSummary(
    val id: String,
    @SerialName("category_id") val categoryId: String,
    @SerialName("venue_id") val venueId: String? = null,
    @SerialName("game_id") val gameId: String? = null,
    @SerialName("author_id") val authorId: String? = null,
    val title: String,
    val body: String,
    @SerialName("is_pinned") val isPinned: Boolean = false,
    @SerialName("is_locked") val isLocked: Boolean = false,
    @SerialName("is_hidden") val isHidden: Boolean = false,
    @SerialName("reply_count") val replyCount: Int = 0,
    @SerialName("last_activity_at") val lastActivityAt: String,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String? = null,
    val author: ForumAuthorSummary = ForumAuthorSummary.DELETED,
    val categoryName: String? = null,
) {
    val bodyExcerpt: String
        get() {
            val flat = body.replace(Regex("\\s+"), " ").trim()
            return if (flat.length <= 160) flat else "${flat.take(159).trimEnd()}…"
        }
}

@Serializable
data class ForumPostItem(
    val id: String,
    @SerialName("thread_id") val threadId: String,
    @SerialName("parent_id") val parentId: String? = null,
    @SerialName("author_id") val authorId: String? = null,
    val body: String,
    @SerialName("is_hidden") val isHidden: Boolean = false,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String? = null,
    val author: ForumAuthorSummary = ForumAuthorSummary.DELETED,
)

data class ForumThreadDraft(
    val categoryId: String,
    val title: String = "",
    val body: String = "",
    val venueId: String? = null,
    val gameId: String? = null,
    val clientRequestId: String = UUID.randomUUID().toString(),
) {
    fun validate(): String? {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        return when {
            !UuidValidator.isValid(categoryId) -> "Select a valid forum category."
            !UuidValidator.isValid(clientRequestId) -> "Invalid idempotency key."
            venueId != null && !UuidValidator.isValid(venueId) -> "Invalid venue reference."
            gameId != null && !UuidValidator.isValid(gameId) -> "Invalid game reference."
            cleanTitle.length !in 3..180 -> "Thread title must be between 3 and 180 characters."
            cleanBody.length !in 5..10_000 -> "Thread body must be between 5 and 10,000 characters."
            else -> null
        }
    }
}

data class ForumReplyDraft(
    val threadId: String,
    val parentId: String? = null,
    val body: String = "",
    val clientRequestId: String = UUID.randomUUID().toString(),
) {
    fun validate(): String? {
        val cleanBody = body.trim()
        return when {
            !UuidValidator.isValid(threadId) -> "Invalid thread reference."
            parentId != null && !UuidValidator.isValid(parentId) -> "Invalid parent post reference."
            !UuidValidator.isValid(clientRequestId) -> "Invalid idempotency key."
            cleanBody.length !in 1..6_000 -> "Reply body must be between 1 and 6,000 characters."
            else -> null
        }
    }
}

object ForumSearchQuerySanitizer {
    private const val MAX_QUERY_LENGTH = 100

    /** Matches `escapeIlikePattern` in `lib/data/forum.ts`. */
    fun escapeIlike(raw: String): String =
        raw
            .replace("*", "")
            .trim()
            .take(MAX_QUERY_LENGTH)
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
}
