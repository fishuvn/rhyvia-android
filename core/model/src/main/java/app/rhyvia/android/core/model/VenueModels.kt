package app.rhyvia.android.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames

@Serializable
enum class InventoryStatus(
    val wireValue: String,
) {
    @SerialName("confirmed")
    CONFIRMED("confirmed"),

    @SerialName("zero_confirmed")
    ZERO_CONFIRMED("zero_confirmed"),

    @SerialName("unknown")
    UNKNOWN("unknown"),
}

@Serializable
enum class VenueStatus(
    val wireValue: String,
) {
    @SerialName("active")
    ACTIVE("active"),

    @SerialName("temporarily_closed")
    TEMPORARILY_CLOSED("temporarily_closed"),

    @SerialName("permanently_closed")
    PERMANENTLY_CLOSED("permanently_closed"),
}

enum class VenueStatusFilter(
    val wireValue: String?,
    val label: String,
) {
    OPEN_AND_TEMP_CLOSED(null, "Open & temp closed"),
    ACTIVE_ONLY("active", "Active only"),
    TEMPORARILY_CLOSED("temporarily_closed", "Temporarily closed"),
    ALL("all", "Include closed"),
}

@Serializable
enum class PaymentType(
    val wireValue: String,
) {
    @SerialName("coins")
    COINS("coins"),

    @SerialName("card")
    CARD("card"),

    @SerialName("cashless")
    CASHLESS("cashless"),

    @SerialName("both")
    BOTH("both"),
}

@Serializable
enum class CabinetCondition(
    val wireValue: String,
) {
    @SerialName("working")
    WORKING("working"),

    @SerialName("minor_issue")
    MINOR_ISSUE("minor_issue"),

    @SerialName("out_of_order")
    OUT_OF_ORDER("out_of_order"),

    @SerialName("unknown")
    UNKNOWN("unknown"),
}

@Serializable
data class VenueGameAggregate(
    val slug: String,
    val name: String,
    @SerialName("short_name")
    val shortName: String,
    @SerialName("accent_color")
    val accentColor: String? = null,
    @SerialName("cabinet_count")
    val cabinetCount: Int = 0,
    @SerialName("working_count")
    val workingCount: Int = 0,
)

@Serializable
data class VenueSummary(
    val id: String,
    val slug: String,
    val name: String,
    val address: String = "",
    val city: String = "",
    val region: String? = null,
    @SerialName("country_code")
    val countryCode: String = "",
    val lat: Double,
    val lng: Double,
    val status: VenueStatus = VenueStatus.ACTIVE,
    @SerialName("is_verified")
    val isVerified: Boolean = false,
    @SerialName("verified_at")
    val verifiedAt: String? = null,
    @SerialName("last_inventory_confirmed_at")
    val lastInventoryConfirmedAt: String? = null,
    @SerialName("total_cabinet_count")
    val totalCabinetCount: Int? = null,
    @SerialName("inventory_status")
    val inventoryStatus: InventoryStatus? = null,
    val games: List<VenueGameAggregate> = emptyList(),
    @SerialName("open_reports_count")
    val openReportsCount: Int = 0,
    @SerialName("distance_km")
    val distanceKm: Double? = null,
) {
    val resolvedTotalCabinetCount: Int
        get() = (totalCabinetCount ?: games.sumOf { it.cabinetCount.coerceAtLeast(0) }).coerceAtLeast(0)

    val resolvedInventoryStatus: InventoryStatus
        get() = inventoryStatus ?: CabinetClusterEngine.deriveInventoryStatus(resolvedTotalCabinetCount, isVerified)
}

@Serializable
data class VenueBoundsMeta(
    val count: Int = 0,
    val totalInBounds: Int = 0,
    val truncated: Boolean = false,
    val limit: Int = 500,
)

@Serializable
data class VenueBoundsResponse(
    val venues: List<VenueSummary> = emptyList(),
    val configured: Boolean = true,
    val meta: VenueBoundsMeta = VenueBoundsMeta(),
)

@Serializable
data class VenueNearbyMeta(
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val radiusKm: Double = 25.0,
    val count: Int = 0,
    val limit: Int = 50,
    val offset: Int = 0,
)

@Serializable
data class VenueNearbyResponse(
    val venues: List<VenueSummary> = emptyList(),
    val configured: Boolean = true,
    val meta: VenueNearbyMeta = VenueNearbyMeta(),
)

@Serializable
data class PublicVenueDetail(
    val id: String,
    val slug: String,
    val name: String,
    val address: String,
    val city: String,
    val region: String? = null,
    @SerialName("country_code")
    val countryCode: String,
    val lat: Double,
    val lng: Double,
    @SerialName("hours_text")
    val hoursText: String? = null,
    @SerialName("website_url")
    val websiteUrl: String? = null,
    val notes: String? = null,
    val status: VenueStatus,
    @SerialName("is_verified")
    val isVerified: Boolean,
    @SerialName("verified_at")
    val verifiedAt: String? = null,
    @SerialName("last_inventory_confirmed_at")
    val lastInventoryConfirmedAt: String? = null,
    @SerialName("total_cabinet_count")
    val totalCabinetCount: Int,
    @SerialName("working_cabinet_count")
    val workingCabinetCount: Int,
    @SerialName("inventory_status")
    val inventoryStatus: InventoryStatus,
    @SerialName("open_reports_count")
    val openReportsCount: Int,
    @SerialName("open_high_severity_reports_count")
    val openHighSeverityReportsCount: Int,
    @SerialName("updated_at")
    val updatedAt: String,
)

@Serializable
data class PublicVenueCabinetGame(
    val slug: String,
    val name: String,
    @SerialName("short_name")
    val shortName: String,
    val publisher: String,
    @SerialName("accent_color")
    val accentColor: String? = null,
)

@Serializable
data class PublicVenueCabinet(
    val id: String,
    val label: String,
    @SerialName("version_edition")
    val versionEdition: String? = null,
    @SerialName("payment_type")
    val paymentType: PaymentType,
    @SerialName("price_amount")
    val priceAmount: Double? = null,
    @SerialName("price_currency")
    val priceCurrency: String? = null,
    val condition: CabinetCondition,
    @SerialName("condition_note")
    val conditionNote: String? = null,
    @SerialName("last_confirmed_at")
    val lastConfirmedAt: String? = null,
    @SerialName("open_reports_count")
    val openReportsCount: Int = 0,
    @SerialName("has_high_severity_report")
    val hasHighSeverityReport: Boolean = false,
    @SerialName("is_working")
    val isWorking: Boolean = false,
    val game: PublicVenueCabinetGame? = null,
)

@Serializable
data class PublicVenuePhoto(
    val id: String,
    @SerialName("cabinet_id")
    val cabinetId: String? = null,
    @OptIn(ExperimentalSerializationApi::class)
    @SerialName("media_id")
    @JsonNames("mediaId")
    val mediaId: String? = null,
    @SerialName("media_url")
    val mediaUrl: String,
    val variants: MediaVariantMap? = null,
    val caption: String? = null,
    @SerialName("photo_type")
    val photoType: String,
    @SerialName("is_cover")
    val isCover: Boolean = false,
    @SerialName("created_at")
    val createdAt: String,
) {
    fun displayUrl(preferred: MediaImageVariant): String? =
        variants?.pickDisplayUrl(preferred, mediaUrl) ?: mediaUrl.trim().takeIf { it.isNotEmpty() }
}

@Serializable
data class PublicVenueDetailResponse(
    val venue: PublicVenueDetail,
    val games: List<VenueGameAggregate> = emptyList(),
    val cabinets: List<PublicVenueCabinet> = emptyList(),
    val photos: List<PublicVenuePhoto> = emptyList(),
)

@Serializable
data class ViewportBounds(
    val minLat: Double,
    val minLng: Double,
    val maxLat: Double,
    val maxLng: Double,
)

data class VenueBoundsQuery(
    val bounds: ViewportBounds,
    val gameSlugs: List<String> = emptyList(),
    val verifiedOnly: Boolean = false,
    val workingOnly: Boolean = false,
    val minCabinets: Int = 0,
    val status: VenueStatusFilter = VenueStatusFilter.OPEN_AND_TEMP_CLOSED,
    val limit: Int = 500,
    val query: String? = null,
) {
    fun normalized(): VenueBoundsQuery =
        copy(
            gameSlugs =
                gameSlugs
                    .map { it.trim().lowercase() }
                    .filter { VenueSlugValidator.isValid(it) }
                    .distinct()
                    .take(MAX_GAME_FILTERS),
            minCabinets = minCabinets.coerceIn(0, MAX_MIN_CABINETS),
            limit = limit.coerceIn(1, MAX_BOUNDS_LIMIT),
            query = query?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_QUERY_LENGTH),
        )

    private companion object {
        const val MAX_GAME_FILTERS = 30
        const val MAX_MIN_CABINETS = 10_000
        const val MAX_BOUNDS_LIMIT = 500
        const val MAX_QUERY_LENGTH = 100
    }
}

data class VenueNearbyQuery(
    val lat: Double,
    val lng: Double,
    val radiusKm: Double = 25.0,
    val gameSlugs: List<String> = emptyList(),
    val verifiedOnly: Boolean = false,
    val workingOnly: Boolean = false,
    val minCabinets: Int = 0,
    val status: VenueStatusFilter = VenueStatusFilter.ACTIVE_ONLY,
    val limit: Int = 50,
    val offset: Int = 0,
    val query: String? = null,
) {
    fun normalized(): VenueNearbyQuery =
        copy(
            radiusKm = radiusKm.coerceIn(1.0, MAX_RADIUS_KM),
            gameSlugs =
                gameSlugs
                    .map { it.trim().lowercase() }
                    .filter { VenueSlugValidator.isValid(it) }
                    .distinct()
                    .take(MAX_GAME_FILTERS),
            minCabinets = minCabinets.coerceIn(0, MAX_MIN_CABINETS),
            limit = limit.coerceIn(1, MAX_NEARBY_LIMIT),
            offset = offset.coerceIn(0, MAX_OFFSET),
            query = query?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_QUERY_LENGTH),
        )

    private companion object {
        const val MAX_RADIUS_KM = 250.0
        const val MAX_GAME_FILTERS = 30
        const val MAX_MIN_CABINETS = 10_000
        const val MAX_NEARBY_LIMIT = 100
        const val MAX_OFFSET = 10_000
        const val MAX_QUERY_LENGTH = 100
    }
}

object VenueSlugValidator {
    private val SLUG_REGEX = Regex("^[a-z0-9]+(?:-[a-z0-9]+)*$")
    const val MAX_LENGTH = 80

    fun isValid(slug: String): Boolean = slug.length in 1..MAX_LENGTH && SLUG_REGEX.matches(slug)
}
