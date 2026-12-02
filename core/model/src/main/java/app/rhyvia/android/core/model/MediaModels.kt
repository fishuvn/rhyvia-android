package app.rhyvia.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class MediaPurpose(
    val wireValue: String,
) {
    @SerialName("venue_photo")
    VENUE_PHOTO("venue_photo"),

    @SerialName("avatar")
    AVATAR("avatar"),

    @SerialName("report_media")
    REPORT_MEDIA("report_media"),
    ;

    val defaultVisibility: MediaVisibility
        get() =
            when (this) {
                VENUE_PHOTO, AVATAR -> MediaVisibility.PUBLIC
                REPORT_MEDIA -> MediaVisibility.PRIVATE
            }

    val maxUploadBytes: Long
        get() = MediaPolicyConstants.maxUploadBytes(this)

    val allowedVariants: List<MediaImageVariant>
        get() = MediaPolicyConstants.allowedVariants(this)
}

@Serializable
enum class MediaVisibility(
    val wireValue: String,
) {
    @SerialName("public")
    PUBLIC("public"),

    @SerialName("private")
    PRIVATE("private"),
}

@Serializable
enum class MediaImageVariant(
    val wireValue: String,
) {
    @SerialName("thumb")
    THUMB("thumb"),

    @SerialName("card")
    CARD("card"),

    @SerialName("detail")
    DETAIL("detail"),
    ;

    val maxDimensionPx: Int
        get() = MediaPolicyConstants.maxDimensionPx(this)
}

@Serializable
enum class MediaProcessingStatus(
    val wireValue: String,
) {
    @SerialName("pending_upload")
    PENDING_UPLOAD("pending_upload"),

    @SerialName("processing")
    PROCESSING("processing"),

    @SerialName("ready")
    READY("ready"),

    @SerialName("failed")
    FAILED("failed"),

    @SerialName("pending_delete")
    PENDING_DELETE("pending_delete"),

    @SerialName("deleted")
    DELETED("deleted"),
    ;

    val isDeliverable: Boolean
        get() = this == READY

    val isTerminal: Boolean
        get() = this == FAILED || this == DELETED
}

@Serializable
enum class MediaDeletionStatus(
    val wireValue: String,
) {
    @SerialName("active")
    ACTIVE("active"),

    @SerialName("queued")
    QUEUED("queued"),

    @SerialName("deleted")
    DELETED("deleted"),

    @SerialName("failed")
    FAILED("failed"),
}

@Serializable
data class MediaVariantMap(
    val thumb: String? = null,
    val card: String? = null,
    val detail: String? = null,
) {
    fun pickDisplayUrl(
        preferred: MediaImageVariant,
        fallbackUrl: String? = null,
    ): String? {
        val candidates =
            when (preferred) {
                MediaImageVariant.THUMB -> listOf(thumb, card, detail, fallbackUrl)
                MediaImageVariant.CARD -> listOf(card, detail, thumb, fallbackUrl)
                MediaImageVariant.DETAIL -> listOf(detail, card, thumb, fallbackUrl)
            }
        return candidates.firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
    }
}

@Serializable
data class MediaUploadAuthorizationRequest(
    val purpose: MediaPurpose,
    val mimeType: String,
    val byteSize: Long,
    val clientRequestId: String,
    val entityId: String? = null,
) {
    fun validate(): String? {
        val normalizedMime = mimeType.trim().lowercase()
        val maxBytes = MediaPolicyConstants.maxUploadBytes(purpose)
        return when {
            !UuidValidator.isValid(clientRequestId) -> "Invalid client request ID."
            entityId != null && !UuidValidator.isValid(entityId) -> "Invalid target entity ID."
            !MediaPolicyConstants.isAllowedMimeType(normalizedMime) ->
                "Unsupported media MIME type: $mimeType."
            byteSize <= 0L || byteSize > maxBytes ->
                "Media size must be between 1 byte and $maxBytes bytes for ${purpose.wireValue}."
            else -> null
        }
    }
}

@Serializable
data class MediaUploadGrant(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val expiresAt: String,
)

@Serializable
data class MediaUploadAuthorizationResponse(
    val mediaId: String,
    val objectKey: String,
    val provider: String,
    val purpose: MediaPurpose,
    val visibility: MediaVisibility,
    val status: MediaProcessingStatus,
    val maxBytes: Long,
    val upload: MediaUploadGrant,
)

@Serializable
data class MediaCompleteUploadRequest(
    val clientRequestId: String? = null,
    val caption: String? = null,
    val photoType: String? = null,
    val cabinetId: String? = null,
)

@Serializable
data class MediaCompleteUploadResponse(
    val mediaId: String,
    val status: MediaProcessingStatus,
    val visibility: MediaVisibility,
    val purpose: MediaPurpose,
    val mimeType: String,
    val byteSize: Long,
    val width: Int,
    val height: Int,
    val exifStripped: Boolean,
    val canonicalUrl: String? = null,
    val variants: MediaVariantMap = MediaVariantMap(),
    val expiresAt: String? = null,
    val idempotentReplay: Boolean = false,
)

@Serializable
data class MediaResolvedUrlResponse(
    val mediaId: String,
    val variant: MediaImageVariant,
    val visibility: MediaVisibility,
    val url: String,
    val cacheControl: String,
    val expiresAt: String? = null,
)

@Serializable
data class MediaDeleteResponse(
    val mediaId: String,
    val deletionStatus: MediaDeletionStatus,
    val retryable: Boolean,
    val idempotentReplay: Boolean = false,
)

@Serializable
data class MediaApiErrorEnvelope(
    val code: String? = null,
    val error: String? = null,
    val message: String? = null,
    val retryable: Boolean? = null,
)

object MediaPolicyConstants {
    const val THUMB_MAX_DIMENSION_PX = 240
    const val CARD_MAX_DIMENSION_PX = 640
    const val DETAIL_MAX_DIMENSION_PX = 1600

    const val AVATAR_MAX_BYTES = 4L * 1024L * 1024L
    const val VENUE_PHOTO_MAX_BYTES = 8L * 1024L * 1024L
    const val REPORT_MEDIA_MAX_BYTES = 8L * 1024L * 1024L

    const val MAX_IMAGE_DIMENSION_PX = 8192
    const val MAX_IMAGE_PIXELS = 25_000_000L

    val ALLOWED_MIME_TYPES: Set<String> =
        setOf(
            "image/jpeg",
            "image/png",
            "image/webp",
            "image/avif",
        )

    private val SIGNED_URL_MARKERS =
        listOf(
            "x-amz-signature=",
            "x-amz-credential=",
            "x-amz-algorithm=",
            "token=",
        )

    fun maxDimensionPx(variant: MediaImageVariant): Int =
        when (variant) {
            MediaImageVariant.THUMB -> THUMB_MAX_DIMENSION_PX
            MediaImageVariant.CARD -> CARD_MAX_DIMENSION_PX
            MediaImageVariant.DETAIL -> DETAIL_MAX_DIMENSION_PX
        }

    fun maxDimensionForPurpose(purpose: MediaPurpose): Int =
        when (purpose) {
            MediaPurpose.AVATAR -> CARD_MAX_DIMENSION_PX
            MediaPurpose.VENUE_PHOTO, MediaPurpose.REPORT_MEDIA -> DETAIL_MAX_DIMENSION_PX
        }

    fun maxUploadBytes(purpose: MediaPurpose): Long =
        when (purpose) {
            MediaPurpose.AVATAR -> AVATAR_MAX_BYTES
            MediaPurpose.VENUE_PHOTO -> VENUE_PHOTO_MAX_BYTES
            MediaPurpose.REPORT_MEDIA -> REPORT_MEDIA_MAX_BYTES
        }

    fun allowedVariants(purpose: MediaPurpose): List<MediaImageVariant> =
        when (purpose) {
            MediaPurpose.AVATAR -> listOf(MediaImageVariant.THUMB, MediaImageVariant.CARD)
            MediaPurpose.VENUE_PHOTO ->
                listOf(MediaImageVariant.THUMB, MediaImageVariant.CARD, MediaImageVariant.DETAIL)
            MediaPurpose.REPORT_MEDIA -> listOf(MediaImageVariant.CARD, MediaImageVariant.DETAIL)
        }

    fun isAllowedMimeType(mimeType: String): Boolean = mimeType.trim().lowercase() in ALLOWED_MIME_TYPES

    fun isSignedOrPrivateUrl(url: String): Boolean {
        val lowered = url.trim().lowercase()
        return SIGNED_URL_MARKERS.any { marker -> lowered.contains(marker) }
    }
}
