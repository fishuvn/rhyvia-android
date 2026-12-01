package app.rhyvia.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Verified `public.profiles` schema (migration 202611290001).
 * Privileged fields (`role`, `is_banned`) are strictly read-only on clients.
 */
@Serializable
data class UserProfile(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    val bio: String? = null,
    @SerialName("home_country") val homeCountry: String? = null,
    val role: String = "user",
    @SerialName("is_banned") val isBanned: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

/**
 * Editable profile fields strictly permitted by RLS `profiles_update_own` and `profileUpdateSchema`.
 * Never includes `role`, `is_banned`, or unverified columns.
 */
data class ProfileEditDraft(
    val username: String,
    val displayName: String = "",
    val bio: String = "",
    val homeCountry: String = "",
) {
    fun normalized(): ProfileEditDraft =
        copy(
            username = username.trim(),
            displayName = displayName.trim(),
            bio = bio.trim(),
            homeCountry = homeCountry.trim().uppercase(),
        )

    fun validate(): String? {
        val norm = normalized()
        return when {
            !USERNAME_RE.matches(norm.username) ->
                "Username must be 3-32 characters (letters, numbers, _ or -)."
            norm.displayName.length > MAX_DISPLAY_NAME ->
                "Display name must be 64 characters or fewer."
            norm.bio.length > MAX_BIO ->
                "Bio must be 500 characters or fewer."
            norm.homeCountry.isNotEmpty() && !COUNTRY_RE.matches(norm.homeCountry) ->
                "Home country must be a 2-letter ISO code (e.g. JP, VN, US)."
            else -> null
        }
    }

    companion object {
        private const val MAX_DISPLAY_NAME = 64
        private const val MAX_BIO = 500
        private val USERNAME_RE = Regex("^[a-zA-Z0-9_-]{3,32}$")
        private val COUNTRY_RE = Regex("^[A-Z]{2}$")

        fun fromProfile(profile: UserProfile): ProfileEditDraft =
            ProfileEditDraft(
                username = profile.username,
                displayName = profile.displayName.orEmpty(),
                bio = profile.bio.orEmpty(),
                homeCountry = profile.homeCountry.orEmpty().trim().uppercase(),
            )
    }
}

@Serializable
data class StorageCleanupCounts(
    val venueMedia: Int = 0,
    val reportMedia: Int = 0,
)

@Serializable
data class AccountDeletionResult(
    val deleted: Boolean = true,
    val idempotent: Boolean = false,
    val storageRemoved: StorageCleanupCounts = StorageCleanupCounts(),
)

object AccountDeletionContract {
    const val CONFIRMATION_TOKEN = "DELETE"
    const val EDGE_FUNCTION_NAME = "account-delete"

    fun isConfirmationValid(input: String): Boolean = input.trim() == CONFIRMATION_TOKEN
}
