package app.rhyvia.android.core.model

import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic, cross-platform Kotlin implementation of RHYVIA's M3 cabinet-aware
 * venue clustering engine (version 1).
 *
 * Parity contract:
 * Matches `maimap/lib/venues/cluster-engine.ts` and `venue-clustering-golden.v1.json`
 * identically across Web (TypeScript), Android (Kotlin), and Apple (Swift).
 */
@Serializable
data class ClusterFilterOptions(
    val gameSlugs: List<String> = emptyList(),
    val workingOnly: Boolean = false,
    val verifiedOnly: Boolean = false,
    val minCabinets: Int = 0,
    val status: String? = null,
)

@Serializable
data class ClusterInput(
    val venues: List<VenueSummary>,
    val zoom: Double,
    val filter: ClusterFilterOptions? = null,
    val radiusPx: Double? = null,
    val totalInBounds: Int? = null,
    val truncated: Boolean? = null,
)

@Serializable
data class ClusterBounds(
    val minLat: Double,
    val minLng: Double,
    val maxLat: Double,
    val maxLng: Double,
)

sealed interface ClusterMarker {
    val kind: String
    val id: String
    val lat: Double
    val lng: Double
    val badgeLabel: String
}

data class VenueClusterMarker(
    override val id: String,
    val venueId: String,
    val slug: String,
    val name: String,
    override val lat: Double,
    override val lng: Double,
    val cabinetCount: Int?,
    val workingCount: Int,
    val inventoryStatus: InventoryStatus,
    override val badgeLabel: String,
    val isVerified: Boolean,
    val openReportsCount: Int,
) : ClusterMarker {
    override val kind: String = "venue"
}

data class GroupClusterMarker(
    override val id: String,
    override val lat: Double,
    override val lng: Double,
    val totalCabinets: Int,
    val venueCount: Int,
    val unknownInventoryVenueCount: Int,
    override val badgeLabel: String,
    val summaryLabel: String,
    val isColocated: Boolean,
    val bounds: ClusterBounds,
    val memberVenueIds: List<String>,
) : ClusterMarker {
    override val kind: String = "cluster"
}

data class ClusterOutput(
    val engineVersion: Int = CabinetClusterEngine.CLUSTER_ENGINE_VERSION,
    val zoom: Double,
    val effectiveZoom: Double,
    val totalVenues: Int,
    val totalCabinets: Int,
    val unknownInventoryVenueCount: Int,
    val totalInBounds: Int?,
    val truncated: Boolean,
    val isExhaustive: Boolean,
    val filteredByGames: List<String>,
    val workingOnly: Boolean,
    val markers: List<ClusterMarker>,
)

data class EffectiveCabinetResult(
    val included: Boolean,
    val effectiveCount: Int?,
    val workingCount: Int,
    val inventoryStatus: InventoryStatus,
)

data class MercatorPoint(
    val x: Double,
    val y: Double,
    val worldSize: Double,
)

object CabinetClusterEngine {
    const val CLUSTER_ENGINE_VERSION = 1
    const val CLUSTER_PIXEL_RADIUS = 52.0
    const val INDIVIDUAL_MIN_ZOOM = 14.0
    const val COLOCATED_DISTANCE_METERS = 15.0
    const val MAX_MERCATOR_LAT = 85.05112878
    const val MERCATOR_TILE_SIZE = 512.0
    const val EARTH_RADIUS_METERS = 6371008.8

    private const val COORD_SCALE = 1_000_000.0
    private const val FNV_OFFSET_BASIS = 0x811c9dc5u
    private const val FNV_PRIME = 0x01000193u
    private const val MAX_ZOOM = 22.0
    private const val BADGE_OVERFLOW_THRESHOLD = 1000

    /** Matches JS `Math.round(x)` (half toward +infinity) to guarantee exact tie parity. */
    private fun jsRound(value: Double): Double = floor(value + 0.5)

    fun roundCoord(value: Double): Double {
        val rounded = jsRound(value * COORD_SCALE) / COORD_SCALE
        return if (rounded == 0.0) 0.0 else rounded
    }

    fun normalizeLongitude(lng: Double): Double {
        val wrapped = ((((lng + 180.0) % 360.0) + 360.0) % 360.0) - 180.0
        return if (wrapped == 0.0) 0.0 else wrapped
    }

    fun quantizeZoom(zoom: Double): Double {
        if (!zoom.isFinite()) return 0.0
        val clamped = zoom.coerceIn(0.0, MAX_ZOOM)
        val quantized = jsRound(clamped * 2.0) / 2.0
        return if (quantized == 0.0) 0.0 else quantized
    }

    fun projectWebMercator(
        lat: Double,
        lng: Double,
        zoom: Double,
    ): MercatorPoint {
        val clampedLat = lat.coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
        val normLng = normalizeLongitude(lng)
        val worldSize = MERCATOR_TILE_SIZE * 2.0.pow(zoom)
        val x = ((normLng + 180.0) / 360.0) * worldSize
        val sinLat = sin((clampedLat * PI) / 180.0)
        val y = (0.5 - ln((1.0 + sinLat) / (1.0 - sinLat)) / (4.0 * PI)) * worldSize
        return MercatorPoint(x = x, y = y, worldSize = worldSize)
    }

    fun haversineDistanceMeters(
        lat1: Double,
        lng1: Double,
        lat2: Double,
        lng2: Double,
    ): Double {
        val toRad = PI / 180.0
        val dLat = (lat2 - lat1) * toRad
        val dLng = (normalizeLongitude(lng2) - normalizeLongitude(lng1)) * toRad
        val radLat1 = lat1 * toRad
        val radLat2 = lat2 * toRad
        val sinHalfLat = sin(dLat / 2.0)
        val sinHalfLng = sin(dLng / 2.0)
        val a =
            sinHalfLat * sinHalfLat +
                cos(radLat1) * cos(radLat2) * sinHalfLng * sinHalfLng
        val c = 2.0 * atan2(sqrt(a), sqrt(max(0.0, 1.0 - a)))
        return EARTH_RADIUS_METERS * c
    }

    fun fnv1a32Hex(input: String): String {
        val bytes = input.encodeToByteArray()
        var hash = FNV_OFFSET_BASIS
        for (byte in bytes) {
            hash = hash xor (byte.toUInt() and 0xffu)
            hash *= FNV_PRIME
        }
        return hash.toString(16).padStart(8, '0')
    }

    fun deriveInventoryStatus(
        totalCabinetCount: Int,
        isVerified: Boolean,
    ): InventoryStatus =
        when {
            totalCabinetCount > 0 -> InventoryStatus.CONFIRMED
            isVerified -> InventoryStatus.ZERO_CONFIRMED
            else -> InventoryStatus.UNKNOWN
        }

    fun formatCabinetBadge(
        count: Int?,
        inventoryStatus: InventoryStatus,
    ): String {
        if (inventoryStatus == InventoryStatus.UNKNOWN || count == null) {
            return "?"
        }
        val safe = max(0, count)
        return if (safe >= BADGE_OVERFLOW_THRESHOLD) "999+" else safe.toString()
    }

    fun formatClusterBadge(
        totalCabinets: Int,
        unknownInventoryVenueCount: Int,
        venueCount: Int,
    ): String {
        if (totalCabinets == 0 && unknownInventoryVenueCount == venueCount) {
            return "?"
        }
        val safe = max(0, totalCabinets)
        return if (safe >= BADGE_OVERFLOW_THRESHOLD) "999+" else safe.toString()
    }

    fun formatClusterSummary(
        totalCabinets: Int,
        venueCount: Int,
        unknownInventoryVenueCount: Int,
    ): String {
        val venueWord = if (venueCount == 1) "venue" else "venues"
        if (totalCabinets == 0 && unknownInventoryVenueCount == venueCount) {
            return "Unknown cabinets · $venueCount $venueWord"
        }
        val cabinetWord = if (totalCabinets == 1) "cabinet" else "cabinets"
        val base = "$totalCabinets $cabinetWord · $venueCount $venueWord"
        return if (unknownInventoryVenueCount > 0) {
            "$base ($unknownInventoryVenueCount unconfirmed)"
        } else {
            base
        }
    }

    fun computeEffectiveCabinetCount(
        venue: VenueSummary,
        filter: ClusterFilterOptions? = null,
    ): EffectiveCabinetResult {
        val selectedGames =
            (filter?.gameSlugs ?: emptyList())
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .toSet()
        val workingOnly = filter?.workingOnly == true
        val verifiedOnly = filter?.verifiedOnly == true
        val minCabinets = max(0, filter?.minCabinets ?: 0)
        val statusFilter = filter?.status

        val failsPrecheck =
            (verifiedOnly && !venue.isVerified) ||
                (!statusFilter.isNullOrEmpty() && statusFilter != "all" && venue.status.wireValue != statusFilter)
        if (failsPrecheck) {
            return EffectiveCabinetResult(
                included = false,
                effectiveCount = 0,
                workingCount = 0,
                inventoryStatus = InventoryStatus.UNKNOWN,
            )
        }

        val rawTotal = venue.resolvedTotalCabinetCount
        val baseStatus = venue.resolvedInventoryStatus

        val matchingGames =
            if (selectedGames.isNotEmpty()) {
                venue.games.filter { selectedGames.contains(it.slug.lowercase()) }
            } else {
                venue.games
            }

        val matchedPhysical =
            if (selectedGames.isEmpty() && venue.games.isEmpty()) {
                rawTotal
            } else {
                matchingGames.sumOf { max(0, it.cabinetCount) }
            }
        val matchedWorking = matchingGames.sumOf { max(0, it.workingCount) }

        return evaluateCabinetInclusion(
            InclusionInput(
                hasSelectedGames = selectedGames.isNotEmpty(),
                workingOnly = workingOnly,
                minCabinets = minCabinets,
                baseStatus = baseStatus,
                matchedPhysical = matchedPhysical,
                matchedWorking = matchedWorking,
            ),
        )
    }

    private data class InclusionInput(
        val hasSelectedGames: Boolean,
        val workingOnly: Boolean,
        val minCabinets: Int,
        val baseStatus: InventoryStatus,
        val matchedPhysical: Int,
        val matchedWorking: Int,
    )

    private fun evaluateCabinetInclusion(ctx: InclusionInput): EffectiveCabinetResult =
        when {
            ctx.hasSelectedGames -> evaluateGameFilteredInclusion(ctx)
            ctx.workingOnly -> evaluateWorkingOnlyInclusion(ctx)
            ctx.baseStatus == InventoryStatus.UNKNOWN ->
                EffectiveCabinetResult(
                    included = ctx.minCabinets == 0,
                    effectiveCount = null,
                    workingCount = 0,
                    inventoryStatus = InventoryStatus.UNKNOWN,
                )
            else -> {
                val ok = ctx.matchedPhysical >= ctx.minCabinets
                EffectiveCabinetResult(
                    included = ok,
                    effectiveCount = if (ok) ctx.matchedPhysical else 0,
                    workingCount = if (ok) ctx.matchedWorking else 0,
                    inventoryStatus = ctx.baseStatus,
                )
            }
        }

    private fun evaluateGameFilteredInclusion(ctx: InclusionInput): EffectiveCabinetResult {
        val activeCount = if (ctx.workingOnly) ctx.matchedWorking else ctx.matchedPhysical
        val ok = activeCount > 0 && activeCount >= ctx.minCabinets
        return EffectiveCabinetResult(
            included = ok,
            effectiveCount = if (ok) activeCount else 0,
            workingCount = if (ok) ctx.matchedWorking else 0,
            inventoryStatus = if (ok) InventoryStatus.CONFIRMED else ctx.baseStatus,
        )
    }

    private fun evaluateWorkingOnlyInclusion(ctx: InclusionInput): EffectiveCabinetResult {
        val ok = ctx.matchedWorking > 0 && ctx.matchedWorking >= ctx.minCabinets
        return EffectiveCabinetResult(
            included = ok,
            effectiveCount = if (ok) ctx.matchedWorking else 0,
            workingCount = if (ok) ctx.matchedWorking else 0,
            inventoryStatus = if (ok) InventoryStatus.CONFIRMED else ctx.baseStatus,
        )
    }

    fun clusterVenues(input: ClusterInput): ClusterOutput {
        val effectiveZoom = quantizeZoom(input.zoom)
        val radiusPx =
            input.radiusPx?.takeIf { it.isFinite() && it > 0.0 } ?: CLUSTER_PIXEL_RADIUS
        val filteredByGames =
            (input.filter?.gameSlugs ?: emptyList())
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() }
                .distinct()
                .sorted()
        val workingOnly = input.filter?.workingOnly == true

        val (qualifying, worldSize) = collectQualifyingEntries(input, effectiveZoom)
        val useIndividualMode = effectiveZoom >= INDIVIDUAL_MIN_ZOOM
        val clusters = groupEntries(qualifying, useIndividualMode, worldSize, radiusPx)
        val (totalCabinets, unknownCount) = tallyClusterTotals(qualifying)

        val markers =
            clusters
                .map { cluster -> materializeMarker(cluster, useIndividualMode) }
                .sortedWith { a, b -> a.id.compareTo(b.id) }

        val resolvedTotalInBounds = input.totalInBounds?.let { max(0, it) }
        val isTruncated =
            (input.truncated == true) ||
                (resolvedTotalInBounds != null && resolvedTotalInBounds > input.venues.size)

        return ClusterOutput(
            engineVersion = CLUSTER_ENGINE_VERSION,
            zoom = if (input.zoom.isFinite()) input.zoom else 0.0,
            effectiveZoom = effectiveZoom,
            totalVenues = qualifying.size,
            totalCabinets = totalCabinets,
            unknownInventoryVenueCount = unknownCount,
            totalInBounds = resolvedTotalInBounds,
            truncated = isTruncated,
            isExhaustive = !isTruncated,
            filteredByGames = filteredByGames,
            workingOnly = workingOnly,
            markers = markers,
        )
    }

    private fun collectQualifyingEntries(
        input: ClusterInput,
        effectiveZoom: Double,
    ): Pair<List<ProjectedEntry>, Double> {
        val worldSize = MERCATOR_TILE_SIZE * 2.0.pow(effectiveZoom)
        val qualifying =
            input.venues
                .mapNotNull { venue -> projectVenueIfQualifying(venue, input.filter, effectiveZoom) }
                .sortedWith { a, b -> a.venue.id.compareTo(b.venue.id) }
        return qualifying to worldSize
    }

    private fun projectVenueIfQualifying(
        venue: VenueSummary,
        filter: ClusterFilterOptions?,
        effectiveZoom: Double,
    ): ProjectedEntry? {
        val validCoords = venue.lat.isFinite() && venue.lng.isFinite() && venue.lat in -90.0..90.0
        if (!validCoords) return null
        val evaluated = computeEffectiveCabinetCount(venue, filter)
        if (!evaluated.included) return null

        val normLat = venue.lat.coerceIn(-90.0, 90.0)
        val normLng = normalizeLongitude(venue.lng)
        val projected = projectWebMercator(normLat, normLng, effectiveZoom)
        return ProjectedEntry(
            venue = venue,
            normLat = normLat,
            normLng = normLng,
            x = projected.x,
            y = projected.y,
            effectiveCount = evaluated.effectiveCount,
            workingCount = evaluated.workingCount,
            inventoryStatus = evaluated.inventoryStatus,
        )
    }

    private fun tallyClusterTotals(qualifying: List<ProjectedEntry>): Pair<Int, Int> {
        var totalCabinets = 0
        var unknownCount = 0
        for (entry in qualifying) {
            if (entry.inventoryStatus == InventoryStatus.UNKNOWN) {
                unknownCount += 1
            } else if (entry.effectiveCount != null) {
                totalCabinets += entry.effectiveCount
            }
        }
        return totalCabinets to unknownCount
    }

    private fun groupEntries(
        qualifying: List<ProjectedEntry>,
        useIndividualMode: Boolean,
        worldSize: Double,
        radiusPx: Double,
    ): List<InternalCluster> {
        val clusters = mutableListOf<InternalCluster>()
        for (entry in qualifying) {
            val bestCluster =
                findClosestCluster(clusters, entry, useIndividualMode, worldSize, radiusPx)
            if (bestCluster != null) {
                bestCluster.members.add(entry)
            } else {
                clusters.add(
                    InternalCluster(
                        anchorX = entry.x,
                        anchorY = entry.y,
                        anchorLat = entry.normLat,
                        anchorLng = entry.normLng,
                        members = mutableListOf(entry),
                    ),
                )
            }
        }
        return clusters
    }

    private fun findClosestCluster(
        clusters: List<InternalCluster>,
        entry: ProjectedEntry,
        useIndividualMode: Boolean,
        worldSize: Double,
        radiusPx: Double,
    ): InternalCluster? {
        var bestCluster: InternalCluster? = null
        var bestDistance = Double.POSITIVE_INFINITY
        val maxDistance = if (useIndividualMode) COLOCATED_DISTANCE_METERS else radiusPx

        for (cluster in clusters) {
            val dist =
                if (useIndividualMode) {
                    haversineDistanceMeters(entry.normLat, entry.normLng, cluster.anchorLat, cluster.anchorLng)
                } else {
                    val rawDx = abs(entry.x - cluster.anchorX)
                    val dx = min(rawDx, worldSize - rawDx)
                    hypot(dx, abs(entry.y - cluster.anchorY))
                }
            if (dist <= maxDistance && dist < bestDistance) {
                bestDistance = dist
                bestCluster = cluster
            }
        }
        return bestCluster
    }

    private fun materializeMarker(
        cluster: InternalCluster,
        useIndividualMode: Boolean,
    ): ClusterMarker {
        if (cluster.members.size == 1) {
            val m = cluster.members[0]
            return VenueClusterMarker(
                id = "venue:${m.venue.id}",
                venueId = m.venue.id,
                slug = m.venue.slug,
                name = m.venue.name,
                lat = roundCoord(m.normLat),
                lng = roundCoord(m.normLng),
                cabinetCount = m.effectiveCount,
                workingCount = m.workingCount,
                inventoryStatus = m.inventoryStatus,
                badgeLabel = formatCabinetBadge(m.effectiveCount, m.inventoryStatus),
                isVerified = m.venue.isVerified,
                openReportsCount = m.venue.openReportsCount,
            )
        }

        val memberIds = cluster.members.map { it.venue.id }
        var clusterCabinets = 0
        var clusterUnknownCount = 0
        var allColocated = true

        for (m in cluster.members) {
            if (m.inventoryStatus == InventoryStatus.UNKNOWN) {
                clusterUnknownCount += 1
            } else if (m.effectiveCount != null) {
                clusterCabinets += m.effectiveCount
            }
            if (allColocated) {
                val distM =
                    haversineDistanceMeters(
                        m.normLat,
                        m.normLng,
                        cluster.anchorLat,
                        cluster.anchorLng,
                    )
                if (distM > COLOCATED_DISTANCE_METERS) {
                    allColocated = false
                }
            }
        }

        val (centroidLat, centroidLng, bounds) = computeClusterCentroidAndBounds(cluster.members)
        return GroupClusterMarker(
            id = "cluster:${fnv1a32Hex(memberIds.joinToString(","))}",
            lat = centroidLat,
            lng = centroidLng,
            totalCabinets = clusterCabinets,
            venueCount = cluster.members.size,
            unknownInventoryVenueCount = clusterUnknownCount,
            badgeLabel = formatClusterBadge(clusterCabinets, clusterUnknownCount, cluster.members.size),
            summaryLabel = formatClusterSummary(clusterCabinets, cluster.members.size, clusterUnknownCount),
            isColocated = useIndividualMode || allColocated,
            bounds = bounds,
            memberVenueIds = memberIds,
        )
    }

    private fun computeClusterCentroidAndBounds(members: List<ProjectedEntry>): Triple<Double, Double, ClusterBounds> {
        var latSum = 0.0
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var rawMinLng = Double.POSITIVE_INFINITY
        var rawMaxLng = Double.NEGATIVE_INFINITY

        for (m in members) {
            latSum += m.normLat
            if (m.normLat < minLat) minLat = m.normLat
            if (m.normLat > maxLat) maxLat = m.normLat
            if (m.normLng < rawMinLng) rawMinLng = m.normLng
            if (m.normLng > rawMaxLng) rawMaxLng = m.normLng
        }

        val meanLat = latSum / members.size
        val (meanLng, minLng, maxLng) =
            if (rawMaxLng - rawMinLng > 180.0) {
                computeAntimeridianLngStats(members, rawMinLng, rawMaxLng)
            } else {
                Triple(members.sumOf { it.normLng } / members.size, rawMinLng, rawMaxLng)
            }

        return Triple(
            roundCoord(meanLat),
            roundCoord(meanLng),
            ClusterBounds(
                minLat = roundCoord(minLat),
                minLng = roundCoord(minLng),
                maxLat = roundCoord(maxLat),
                maxLng = roundCoord(maxLng),
            ),
        )
    }

    private fun computeAntimeridianLngStats(
        members: List<ProjectedEntry>,
        rawMinLng: Double,
        rawMaxLng: Double,
    ): Triple<Double, Double, Double> {
        var sinSum = 0.0
        var cosSum = 0.0
        var westOfDateLineMin = Double.POSITIVE_INFINITY
        var eastOfDateLineMax = Double.NEGATIVE_INFINITY

        for (m in members) {
            val rad = (m.normLng * PI) / 180.0
            sinSum += sin(rad)
            cosSum += cos(rad)
            if (m.normLng >= 0.0) {
                westOfDateLineMin = min(westOfDateLineMin, m.normLng)
            } else {
                eastOfDateLineMax = max(eastOfDateLineMax, m.normLng)
            }
        }

        val meanLng = normalizeLongitude((atan2(sinSum, cosSum) * 180.0) / PI)
        val minLng = if (westOfDateLineMin.isFinite()) westOfDateLineMin else rawMinLng
        val maxLng = if (eastOfDateLineMax.isFinite()) eastOfDateLineMax else rawMaxLng
        return Triple(meanLng, minLng, maxLng)
    }

    private data class ProjectedEntry(
        val venue: VenueSummary,
        val normLat: Double,
        val normLng: Double,
        val x: Double,
        val y: Double,
        val effectiveCount: Int?,
        val workingCount: Int,
        val inventoryStatus: InventoryStatus,
    )

    private class InternalCluster(
        val anchorX: Double,
        val anchorY: Double,
        val anchorLat: Double,
        val anchorLng: Double,
        val members: MutableList<ProjectedEntry>,
    )
}
