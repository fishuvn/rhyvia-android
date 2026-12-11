package app.rhyvia.android.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ClusterZoomPlan(
    val lat: Double,
    val lng: Double,
    val zoom: Double,
    val bounds: ClusterBounds? = null,
)

data class InventoryStatusDescriptor(
    val label: String,
    val shortLabel: String,
    val isWarning: Boolean,
    val isHealthy: Boolean,
)

object VenueDiscoveryGeometry {
    private const val MIN_SPAN = 0.0001
    private const val ZOOM_SHIFT_THRESHOLD = 1.25
    private const val PAN_FRACTION_THRESHOLD = 0.18
    private const val CLOSE_ZOOM_METERS_THRESHOLD = 150.0
    private const val METERS_PER_KM = 1000.0
    private val DATE_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US).withZone(ZoneOffset.UTC)

    fun wrapLongitude(lng: Double): Double {
        require(lng.isFinite()) { "Longitude must be finite." }
        if (lng == 180.0) return 180.0
        val wrapped = ((((lng + 180.0) % 360.0) + 360.0) % 360.0) - 180.0
        val adjusted = if (wrapped == -180.0 && lng > 0.0) 180.0 else wrapped
        return if (adjusted == 0.0) 0.0 else adjusted
    }

    fun haversineDistanceKm(
        lat1: Double,
        lng1: Double,
        lat2: Double,
        lng2: Double,
    ): Double = CabinetClusterEngine.haversineDistanceMeters(lat1, lng1, lat2, lng2) / METERS_PER_KM

    fun hasMeaningfulBoundsShift(
        previous: ViewportBounds?,
        next: ViewportBounds,
        previousZoom: Double,
        nextZoom: Double,
    ): Boolean {
        if (previous == null) return false
        if (abs(nextZoom - previousZoom) >= ZOOM_SHIFT_THRESHOLD) return true

        val prevCenter = boundsCenter(previous)
        val nextCenter = boundsCenter(next)
        val dLat = abs(nextCenter.lat - prevCenter.lat)
        val rawDLng = abs(nextCenter.lng - prevCenter.lng)
        val dLng = min(rawDLng, 360.0 - rawDLng)

        val shiftedFarEnough =
            dLat >= prevCenter.latSpan * PAN_FRACTION_THRESHOLD ||
                dLng >= prevCenter.lngSpan * PAN_FRACTION_THRESHOLD
        val shiftedAtCloseZoom =
            nextZoom >= CabinetClusterEngine.INDIVIDUAL_MIN_ZOOM &&
                CabinetClusterEngine.haversineDistanceMeters(
                    prevCenter.lat,
                    prevCenter.lng,
                    nextCenter.lat,
                    nextCenter.lng,
                ) >= CLOSE_ZOOM_METERS_THRESHOLD

        return shiftedFarEnough || shiftedAtCloseZoom
    }

    fun computeClusterZoomPlan(
        cluster: GroupClusterMarker,
        currentZoom: Double,
    ): ClusterZoomPlan {
        val nextZoom =
            min(
                16.0,
                max(currentZoom.roundToInt().toDouble() + 2.0, CabinetClusterEngine.INDIVIDUAL_MIN_ZOOM),
            )
        val latSpan = abs(cluster.bounds.maxLat - cluster.bounds.minLat)
        val lngSpan =
            if (cluster.bounds.minLng > cluster.bounds.maxLng) {
                (180.0 - cluster.bounds.minLng) + (cluster.bounds.maxLng + 180.0)
            } else {
                abs(cluster.bounds.maxLng - cluster.bounds.minLng)
            }

        return if (cluster.isColocated || (latSpan < 0.0005 && lngSpan < 0.0005)) {
            ClusterZoomPlan(
                lat = cluster.lat,
                lng = cluster.lng,
                zoom = max(currentZoom, 16.0),
                bounds = null,
            )
        } else {
            ClusterZoomPlan(
                lat = cluster.lat,
                lng = cluster.lng,
                zoom = nextZoom,
                bounds = cluster.bounds,
            )
        }
    }

    fun containsPoint(
        bounds: ViewportBounds,
        lat: Double,
        lng: Double,
    ): Boolean {
        if (!lat.isFinite() || !lng.isFinite()) return false
        val latOk = lat in bounds.minLat..bounds.maxLat
        val minLng = wrapLongitude(bounds.minLng)
        val maxLng = wrapLongitude(bounds.maxLng)
        val normLng = wrapLongitude(lng)
        val lngOk =
            if (bounds.maxLng - bounds.minLng >= 360.0) {
                true
            } else if (minLng > maxLng) {
                normLng >= minLng || normLng <= maxLng
            } else {
                normLng in minLng..maxLng
            }
        return latOk && lngOk
    }

    fun describeInventoryStatus(
        status: InventoryStatus,
        cabinetCount: Int?,
    ): InventoryStatusDescriptor =
        when (status) {
            InventoryStatus.UNKNOWN ->
                InventoryStatusDescriptor(
                    label = "Inventory unconfirmed",
                    shortLabel = "Unknown (?)",
                    isWarning = true,
                    isHealthy = false,
                )
            InventoryStatus.ZERO_CONFIRMED ->
                InventoryStatusDescriptor(
                    label = "Moderator verified: 0 cabinets",
                    shortLabel = "0 confirmed",
                    isWarning = false,
                    isHealthy = false,
                )
            InventoryStatus.CONFIRMED -> {
                val count = max(0, cabinetCount ?: 0)
                val unit = if (count == 1) "cabinet" else "cabinets"
                InventoryStatusDescriptor(
                    label = "$count confirmed $unit",
                    shortLabel = "$count ${if (count == 1) "cab" else "cabs"}",
                    isWarning = false,
                    isHealthy = true,
                )
            }
        }

    fun formatFreshnessTimestamp(
        iso: String?,
        nowEpochMs: Long = System.currentTimeMillis(),
    ): String? {
        if (iso.isNullOrBlank()) return null
        val instant = runCatching { Instant.parse(iso) }.getOrNull() ?: return null
        val diffMs = nowEpochMs - instant.toEpochMilli()
        return when {
            diffMs in 0L until 3_600_000L -> "Just now"
            diffMs in 3_600_000L until 86_400_000L -> "${diffMs / 3_600_000L}h ago"
            diffMs in 86_400_000L until 172_800_000L -> "Yesterday"
            diffMs in 172_800_000L until 2_592_000_000L -> "${diffMs / 86_400_000L}d ago"
            else -> DATE_FORMATTER.format(instant)
        }
    }

    fun formatDistanceCompact(km: Double): String {
        if (!km.isFinite() || km < 0.0) return ""
        return when {
            km < 1.0 -> "${(km * METERS_PER_KM).roundToInt()} m"
            km < 10.0 -> String.format(Locale.US, "%.1f km", km)
            else -> "${km.roundToInt()} km"
        }
    }

    private data class BoundsCenterMeta(
        val lat: Double,
        val lng: Double,
        val latSpan: Double,
        val lngSpan: Double,
    )

    private fun boundsCenter(bounds: ViewportBounds): BoundsCenterMeta {
        val latSpan = max(MIN_SPAN, abs(bounds.maxLat - bounds.minLat))
        val minLng = wrapLongitude(bounds.minLng)
        val maxLng = wrapLongitude(bounds.maxLng)
        val crosses = minLng > maxLng
        val lngSpan =
            if (crosses) {
                max(MIN_SPAN, (180.0 - minLng) + (maxLng + 180.0))
            } else {
                max(MIN_SPAN, maxLng - minLng)
            }
        val centerLng =
            if (crosses) {
                wrapLongitude(minLng + lngSpan / 2.0)
            } else {
                wrapLongitude((minLng + maxLng) / 2.0)
            }
        return BoundsCenterMeta(
            lat = (bounds.minLat + bounds.maxLat) / 2.0,
            lng = centerLng,
            latSpan = latSpan,
            lngSpan = lngSpan,
        )
    }
}

/**
 * Pure Kotlin GeoJSON builder feeding MapLibre Native `GeoJsonSource` directly from
 * `CabinetClusterEngine` markers (cluster = false; never uses MapLibre's `point_count`).
 */
object VenueMarkersGeoJsonBuilder {
    fun buildFeatureCollectionJson(
        markers: List<ClusterMarker>,
        selectedMarkerId: String?,
        isDarkTheme: Boolean,
    ): String {
        val features =
            buildJsonArray {
                for (marker in markers) {
                    if (!marker.lat.isFinite() || !marker.lng.isFinite()) continue
                    val selected = selectedMarkerId == marker.id
                    add(buildFeature(marker, selected, isDarkTheme))
                }
            }
        val collection =
            buildJsonObject {
                put("type", "FeatureCollection")
                put("features", features)
            }
        return collection.toString()
    }

    private fun buildFeature(
        marker: ClusterMarker,
        selected: Boolean,
        isDarkTheme: Boolean,
    ): JsonObject =
        buildJsonObject {
            put("type", "Feature")
            put(
                "geometry",
                buildJsonObject {
                    put("type", "Point")
                    put(
                        "coordinates",
                        JsonArray(listOf(JsonPrimitive(marker.lng), JsonPrimitive(marker.lat))),
                    )
                },
            )
            put("properties", buildProperties(marker, selected, isDarkTheme))
        }

    private fun buildProperties(
        marker: ClusterMarker,
        selected: Boolean,
        isDarkTheme: Boolean,
    ): JsonObject =
        when (marker) {
            is GroupClusterMarker -> buildClusterProperties(marker, selected, isDarkTheme)
            is VenueClusterMarker -> buildVenueProperties(marker, selected, isDarkTheme)
        }

    private data class MarkerPalette(
        val fillColor: String,
        val strokeColor: String,
        val textColor: String,
        val haloColor: String = fillColor,
    )

    /** The native label overlay uses the same selection and contrast rules as the GeoJSON. */
    fun badgeTextColor(
        marker: ClusterMarker,
        selected: Boolean,
        isDarkTheme: Boolean,
    ): String =
        when (marker) {
            is GroupClusterMarker -> resolveClusterPalette(marker, selected, isDarkTheme)
            is VenueClusterMarker -> resolveVenuePalette(marker.inventoryStatus, selected, isDarkTheme)
        }.textColor

    private fun resolveClusterPalette(
        cluster: GroupClusterMarker,
        selected: Boolean,
        isDarkTheme: Boolean,
    ): MarkerPalette {
        val fillColor =
            if (selected) {
                if (isDarkTheme) "#4D88FF" else "#1756D6"
            } else {
                if (isDarkTheme) "#F1EFEA" else "#12151C"
            }
        val textColor = if (selected || !isDarkTheme) "#FFFFFF" else "#0E1117"
        val haloColor =
            if (selected) {
                fillColor
            } else if (cluster.unknownInventoryVenueCount > 0) {
                if (isDarkTheme) "#FBBF24" else "#9A5B00"
            } else {
                fillColor
            }
        return MarkerPalette(
            fillColor = fillColor,
            strokeColor = if (isDarkTheme) "#0E1117" else "#FFFFFF",
            textColor = textColor,
            haloColor = haloColor,
        )
    }

    private fun resolveVenuePalette(
        status: InventoryStatus,
        selected: Boolean,
        isDarkTheme: Boolean,
    ): MarkerPalette {
        if (selected) {
            return MarkerPalette(
                fillColor = if (isDarkTheme) "#4D88FF" else "#1756D6",
                strokeColor = if (isDarkTheme) "#FFFFFF" else "#12151C",
                textColor = "#FFFFFF",
            )
        }
        return when (status) {
            InventoryStatus.UNKNOWN ->
                MarkerPalette(
                    fillColor = if (isDarkTheme) "#3F4C63" else "#636978",
                    strokeColor = if (isDarkTheme) "#0E1117" else "#FFFFFF",
                    textColor = "#FFFFFF",
                )
            InventoryStatus.ZERO_CONFIRMED ->
                MarkerPalette(
                    fillColor = if (isDarkTheme) "#1F2633" else "#FFFFFF",
                    strokeColor = if (isDarkTheme) "#34D399" else "#0C7A4D",
                    textColor = if (isDarkTheme) "#F1EFEA" else "#12151C",
                )
            InventoryStatus.CONFIRMED ->
                MarkerPalette(
                    fillColor = if (isDarkTheme) "#E0462E" else "#D9361F",
                    strokeColor = if (isDarkTheme) "#0E1117" else "#FFFFFF",
                    textColor = "#FFFFFF",
                )
        }
    }

    private fun buildClusterProperties(
        cluster: GroupClusterMarker,
        selected: Boolean,
        isDarkTheme: Boolean,
    ): JsonObject {
        val baseRadius =
            when {
                cluster.totalCabinets >= 100 -> 27.0
                cluster.totalCabinets >= 25 -> 23.0
                else -> 19.0
            }
        val palette = resolveClusterPalette(cluster, selected, isDarkTheme)
        return buildJsonObject {
            put("kind", "cluster")
            put("id", cluster.id)
            put("badgeLabel", cluster.badgeLabel)
            put("cabinetCount", cluster.totalCabinets)
            put("venueCount", cluster.venueCount)
            put("unknownInventoryVenueCount", cluster.unknownInventoryVenueCount)
            put("isColocated", cluster.isColocated)
            put("selected", selected)
            put("radius", baseRadius)
            put("haloRadius", baseRadius + if (selected) 6.0 else 4.0)
            put("fillColor", palette.fillColor)
            put("strokeColor", palette.strokeColor)
            put("strokeWidth", if (selected) 3.0 else 2.5)
            put("haloColor", palette.haloColor)
            put("textColor", palette.textColor)
            put("textSize", if (cluster.totalCabinets >= 100) 13.0 else 12.0)
        }
    }

    private fun buildVenueProperties(
        venue: VenueClusterMarker,
        selected: Boolean,
        isDarkTheme: Boolean,
    ): JsonObject {
        val radius =
            when {
                selected -> 17.0
                (venue.cabinetCount ?: 0) >= 20 -> 16.0
                else -> 14.0
            }
        val palette = resolveVenuePalette(venue.inventoryStatus, selected, isDarkTheme)
        return buildJsonObject {
            put("kind", "venue")
            put("id", venue.id)
            put("venueId", venue.venueId)
            put("slug", venue.slug)
            put("badgeLabel", venue.badgeLabel)
            put("inventoryStatus", venue.inventoryStatus.wireValue)
            put("cabinetCount", venue.cabinetCount ?: 0)
            put("openReportsCount", venue.openReportsCount)
            put("selected", selected)
            put("radius", radius)
            put("warningRadius", if (selected) 21.0 else 18.0)
            put("fillColor", palette.fillColor)
            put("strokeColor", palette.strokeColor)
            put("strokeWidth", if (selected) 3.0 else 2.5)
            put("textColor", palette.textColor)
            put("textSize", 11.5)
        }
    }
}
