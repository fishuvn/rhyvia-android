package app.rhyvia.android.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID

object UuidValidator {
    private val UUID_RE =
        Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun isValid(value: String?): Boolean = value != null && UUID_RE.matches(value.trim())

    fun newId(): String = UUID.randomUUID().toString()
}

@Serializable
enum class ProblemReportCategory(
    val wireValue: String,
    val label: String,
) {
    @SerialName("hardware_issue")
    HARDWARE_ISSUE("hardware_issue", "Hardware issue"),

    @SerialName("network_offline")
    NETWORK_OFFLINE("network_offline", "Network offline"),

    @SerialName("payment_issue")
    PAYMENT_ISSUE("payment_issue", "Payment issue"),

    @SerialName("venue_closed")
    VENUE_CLOSED("venue_closed", "Venue closed"),

    @SerialName("wrong_location")
    WRONG_LOCATION("wrong_location", "Wrong location"),

    @SerialName("other")
    OTHER("other", "Other"),
}

@Serializable
enum class ProblemReportSeverity(
    val wireValue: String,
    val label: String,
) {
    @SerialName("low")
    LOW("low", "Low"),

    @SerialName("medium")
    MEDIUM("medium", "Medium"),

    @SerialName("high")
    HIGH("high", "High"),
}

@Serializable
enum class ProblemReportStatus(
    val wireValue: String,
    val label: String,
) {
    @SerialName("open")
    OPEN("open", "Open"),

    @SerialName("acknowledged")
    ACKNOWLEDGED("acknowledged", "Acknowledged"),

    @SerialName("resolved")
    RESOLVED("resolved", "Resolved"),

    @SerialName("dismissed")
    DISMISSED("dismissed", "Dismissed"),
}

data class ProblemReportDraft(
    val clientRequestId: String = UuidValidator.newId(),
    val venueId: String,
    val cabinetId: String? = null,
    val category: ProblemReportCategory = ProblemReportCategory.HARDWARE_ISSUE,
    val severity: ProblemReportSeverity = ProblemReportSeverity.MEDIUM,
    val title: String = "",
    val description: String = "",
) {
    fun validate(): String? {
        val trimmedTitle = title.trim()
        val trimmedDescription = description.trim()
        return when {
            !UuidValidator.isValid(clientRequestId) -> "Invalid idempotency key."
            !UuidValidator.isValid(venueId) -> "Invalid venue identifier."
            cabinetId != null && !UuidValidator.isValid(cabinetId) -> "Invalid cabinet identifier."
            trimmedTitle.length !in 3..160 -> "Title must be between 3 and 160 characters."
            trimmedDescription.length !in 5..2000 -> "Description must be between 5 and 2,000 characters."
            else -> null
        }
    }
}

@Serializable
data class ProblemReportRecord(
    val id: String,
    @SerialName("venue_id") val venueId: String,
    @SerialName("cabinet_id") val cabinetId: String? = null,
    @SerialName("reporter_id") val reporterId: String? = null,
    val category: ProblemReportCategory,
    val severity: ProblemReportSeverity,
    val title: String,
    val description: String,
    val status: ProblemReportStatus = ProblemReportStatus.OPEN,
    @SerialName("resolution_note") val resolutionNote: String? = null,
    @SerialName("resolved_at") val resolvedAt: String? = null,
    @SerialName("created_at") val createdAt: String,
)

@Serializable
enum class VenueChangeRequestType(
    val wireValue: String,
    val label: String,
) {
    @SerialName("create_venue")
    CREATE_VENUE("create_venue", "New arcade"),

    @SerialName("update_venue")
    UPDATE_VENUE("update_venue", "Venue details"),

    @SerialName("cabinet_change")
    CABINET_CHANGE("cabinet_change", "Cabinet lineup"),
}

@Serializable
enum class VenueChangeRequestStatus(
    val wireValue: String,
    val label: String,
) {
    @SerialName("pending")
    PENDING("pending", "Pending review"),

    @SerialName("approved")
    APPROVED("approved", "Approved"),

    @SerialName("rejected")
    REJECTED("rejected", "Rejected"),
}

@Serializable
data class VenueChangePayload(
    val name: String? = null,
    val address: String? = null,
    val city: String? = null,
    val region: String? = null,
    @SerialName("country_code") val countryCode: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    @SerialName("hours_text") val hoursText: String? = null,
    @SerialName("website_url") val websiteUrl: String? = null,
    val notes: String? = null,
    val status: String? = null,
) {
    fun hasAnyField(): Boolean =
        listOf(name, address, city, region, countryCode, hoursText, websiteUrl, notes, status)
            .any { !it.isNullOrBlank() } || lat != null || lng != null

    fun normalized(): VenueChangePayload =
        copy(
            name = name?.trim()?.takeIf { it.isNotEmpty() },
            address = address?.trim()?.takeIf { it.isNotEmpty() },
            city = city?.trim()?.takeIf { it.isNotEmpty() },
            region = region?.trim()?.takeIf { it.isNotEmpty() },
            countryCode = countryCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
            hoursText = hoursText?.trim()?.takeIf { it.isNotEmpty() },
            websiteUrl = websiteUrl?.trim()?.takeIf { it.isNotEmpty() },
            notes = notes?.trim()?.takeIf { it.isNotEmpty() },
            status = status?.trim()?.lowercase()?.takeIf { it.isNotEmpty() },
        )
}

data class VenueChangeRequestDraft(
    val clientRequestId: String = UuidValidator.newId(),
    val requestType: VenueChangeRequestType = VenueChangeRequestType.UPDATE_VENUE,
    val venueId: String? = null,
    val reason: String = "",
    val payload: VenueChangePayload = VenueChangePayload(),
) {
    fun validate(): String? {
        val trimmedReason = reason.trim()
        val norm = payload.normalized()
        val encodedBytes = VALIDATION_JSON.encodeToString(norm).encodeToByteArray().size
        return when {
            !UuidValidator.isValid(clientRequestId) -> "Invalid idempotency key."
            trimmedReason.length !in 3..1000 -> "Reason must be between 3 and 1,000 characters."
            requestType == VenueChangeRequestType.CREATE_VENUE && venueId != null ->
                "New venue requests must not specify an existing venue ID."
            requestType != VenueChangeRequestType.CREATE_VENUE && !UuidValidator.isValid(venueId) ->
                "Venue update requests require a valid venue ID."
            !norm.hasAnyField() -> "Include at least one proposed field change."
            encodedBytes > MAX_PAYLOAD_BYTES -> "Change payload exceeds the 64 KB server limit."
            else -> validateCreateAndBounds(norm)
        }
    }

    private fun validateCreateAndBounds(norm: VenueChangePayload): String? =
        validateCoordinatesAndCountry(norm) ?: validateCreateFields(norm)

    private fun validateCoordinatesAndCountry(norm: VenueChangePayload): String? {
        val latBad = norm.lat?.let { !it.isFinite() || it !in -90.0..90.0 } == true
        val lngBad = norm.lng?.let { !it.isFinite() || it !in -180.0..180.0 } == true
        val countryBad = norm.countryCode?.let { !COUNTRY_CODE_RE.matches(it) } == true
        return when {
            latBad || lngBad -> "Latitude/longitude coordinates are out of range."
            countryBad -> "Country code must be a 2-letter ISO code (e.g. JP, VN, US)."
            else -> null
        }
    }

    private fun validateCreateFields(norm: VenueChangePayload): String? {
        if (requestType != VenueChangeRequestType.CREATE_VENUE) return null
        val required = listOf<Any?>(norm.name, norm.address, norm.city, norm.countryCode, norm.lat, norm.lng)
        return if (required.any { it == null }) {
            "New venue requests require name, address, city, country code, and coordinates."
        } else {
            null
        }
    }

    companion object {
        private const val MAX_PAYLOAD_BYTES = 65_536
        private val COUNTRY_CODE_RE = Regex("^[A-Z]{2}$")
        private val VALIDATION_JSON = Json { encodeDefaults = false }
    }
}

@Serializable
data class VenueChangeRequestRecord(
    val id: String,
    @SerialName("request_type") val requestType: VenueChangeRequestType,
    @SerialName("venue_id") val venueId: String? = null,
    val reason: String,
    val status: VenueChangeRequestStatus = VenueChangeRequestStatus.PENDING,
    @SerialName("review_note") val reviewNote: String? = null,
    @SerialName("reviewed_at") val reviewedAt: String? = null,
    @SerialName("created_at") val createdAt: String,
)

data class CabinetConfirmationResult(
    val cabinetId: String,
    val confirmedAt: String,
)
