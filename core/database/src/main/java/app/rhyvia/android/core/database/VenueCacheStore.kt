package app.rhyvia.android.core.database

import androidx.room.withTransaction
import app.rhyvia.android.core.model.CabinetClusterEngine
import app.rhyvia.android.core.model.ClusterFilterOptions
import app.rhyvia.android.core.model.PublicVenueDetailResponse
import app.rhyvia.android.core.model.VenueBoundsQuery
import app.rhyvia.android.core.model.VenueDiscoveryGeometry
import app.rhyvia.android.core.model.VenueNearbyQuery
import app.rhyvia.android.core.model.VenueSummary
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

data class CachedVenueListSnapshot(
    val venues: List<VenueSummary>,
    val oldestFetchedAtEpochMs: Long?,
    val isStale: Boolean,
)

data class CachedVenueDetailSnapshot(
    val detail: PublicVenueDetailResponse,
    val fetchedAtEpochMs: Long,
    val isStale: Boolean,
)

interface VenueCacheStore {
    suspend fun saveViewportVenues(
        venues: List<VenueSummary>,
        accessedAtEpochMs: Long,
        fetchedAtEpochMs: Long,
    )

    suspend fun queryViewportVenues(
        query: VenueBoundsQuery,
        nowEpochMs: Long,
    ): CachedVenueListSnapshot

    suspend fun queryNearbyVenues(
        query: VenueNearbyQuery,
        nowEpochMs: Long,
    ): CachedVenueListSnapshot

    suspend fun saveVenueDetail(
        detail: PublicVenueDetailResponse,
        viewedAtEpochMs: Long,
        fetchedAtEpochMs: Long,
    ): Boolean

    suspend fun readVenueDetail(
        slug: String,
        nowEpochMs: Long,
    ): CachedVenueDetailSnapshot?

    suspend fun countRecentVenueDetails(): Int

    suspend fun countViewportVenues(): Int
}

/**
 * Room-backed transactional cache store for public venue discovery data.
 *
 * Strictly stores public `VenueSummary` and `PublicVenueDetailResponse` payloads only
 * (zero reporter identities, zero uploader IDs, zero private moderation records).
 */
class RoomVenueCacheStore(
    private val database: RhyviaDatabase,
    private val json: Json = DefaultJson,
) : VenueCacheStore {
    private val dao: CacheDao = database.cacheDao()
    private val writeMutex = Mutex()

    override suspend fun saveViewportVenues(
        venues: List<VenueSummary>,
        accessedAtEpochMs: Long,
        fetchedAtEpochMs: Long,
    ) {
        if (venues.isEmpty()) return
        writeMutex.withLock {
            database.withTransaction {
                for (venue in venues) {
                    val existingFetchedAt = dao.getViewportVenueFetchedAt(venue.id)
                    if (existingFetchedAt != null && fetchedAtEpochMs < existingFetchedAt) {
                        continue
                    }
                    // Strip transient per-request distance_km before caching globally
                    val sanitized = venue.copy(distanceKm = null)
                    dao.upsertViewportVenue(
                        CachedViewportVenueEntity(
                            id = sanitized.id,
                            slug = sanitized.slug,
                            lat = sanitized.lat,
                            lng = sanitized.lng,
                            payloadJson = json.encodeToString(VenueSummary.serializer(), sanitized),
                            lastAccessedAtEpochMs = accessedAtEpochMs,
                            fetchedAtEpochMs = fetchedAtEpochMs,
                        ),
                    )
                }
                dao.pruneViewportVenuesToCap(CacheBounds.MAX_CACHED_VIEWPORT_VENUES)
            }
        }
    }

    override suspend fun queryViewportVenues(
        query: VenueBoundsQuery,
        nowEpochMs: Long,
    ): CachedVenueListSnapshot {
        val normalized = query.normalized()
        val filter =
            ClusterFilterOptions(
                gameSlugs = normalized.gameSlugs,
                workingOnly = normalized.workingOnly,
                verifiedOnly = normalized.verifiedOnly,
                minCabinets = normalized.minCabinets,
                status = normalized.status.wireValue,
            )
        val matched =
            dao.getAllViewportVenues().mapNotNull { row ->
                decodeViewportMatch(row, normalized, filter)
            }

        val limited =
            matched
                .sortedWith(
                    compareByDescending<Pair<VenueSummary, Long>> { it.first.isVerified }
                        .thenByDescending { it.first.resolvedTotalCabinetCount }
                        .thenBy { it.first.name }
                        .thenBy { it.first.id },
                ).take(normalized.limit)

        val oldest = limited.minOfOrNull { it.second }
        val stale =
            oldest == null ||
                CacheBounds.isStale(oldest, nowEpochMs, CacheBounds.VIEWPORT_VENUES_TTL_MS)

        return CachedVenueListSnapshot(
            venues = limited.map { it.first },
            oldestFetchedAtEpochMs = oldest,
            isStale = stale,
        )
    }

    override suspend fun queryNearbyVenues(
        query: VenueNearbyQuery,
        nowEpochMs: Long,
    ): CachedVenueListSnapshot {
        val normalized = query.normalized()
        val filter =
            ClusterFilterOptions(
                gameSlugs = normalized.gameSlugs,
                workingOnly = normalized.workingOnly,
                verifiedOnly = normalized.verifiedOnly,
                minCabinets = normalized.minCabinets,
                status = normalized.status.wireValue,
            )
        val matched =
            dao.getAllViewportVenues().mapNotNull { row ->
                decodeNearbyMatch(row, normalized, filter)
            }

        val sorted =
            matched
                .sortedWith(
                    compareBy<Pair<VenueSummary, Long>> { it.first.distanceKm ?: Double.POSITIVE_INFINITY }
                        .thenBy { it.first.id },
                ).drop(normalized.offset)
                .take(normalized.limit)

        val oldest = sorted.minOfOrNull { it.second }
        val stale =
            oldest == null ||
                CacheBounds.isStale(oldest, nowEpochMs, CacheBounds.VIEWPORT_VENUES_TTL_MS)

        return CachedVenueListSnapshot(
            venues = sorted.map { it.first },
            oldestFetchedAtEpochMs = oldest,
            isStale = stale,
        )
    }

    override suspend fun saveVenueDetail(
        detail: PublicVenueDetailResponse,
        viewedAtEpochMs: Long,
        fetchedAtEpochMs: Long,
    ): Boolean =
        writeMutex.withLock {
            database.withTransaction {
                val existingFetchedAt = dao.getRecentVenueFetchedAt(detail.venue.id)
                if (existingFetchedAt != null && fetchedAtEpochMs < existingFetchedAt) {
                    return@withTransaction false
                }
                dao.upsertVenue(
                    CachedRecentVenueEntity(
                        id = detail.venue.id,
                        slug = detail.venue.slug.lowercase(),
                        name = detail.venue.name,
                        city = detail.venue.city,
                        countryCode = detail.venue.countryCode,
                        payloadJson = json.encodeToString(PublicVenueDetailResponse.serializer(), detail),
                        lastViewedAtEpochMs = viewedAtEpochMs,
                        fetchedAtEpochMs = fetchedAtEpochMs,
                    ),
                )
                dao.pruneVenuesToCap(CacheBounds.MAX_CACHED_VENUES)
                true
            }
        }

    override suspend fun readVenueDetail(
        slug: String,
        nowEpochMs: Long,
    ): CachedVenueDetailSnapshot? {
        val row = dao.getRecentVenueBySlug(slug.trim().lowercase()) ?: return null
        val parsed =
            runCatching {
                json.decodeFromString(PublicVenueDetailResponse.serializer(), row.payloadJson)
            }.getOrNull() ?: return null
        val isStale = CacheBounds.isStale(row.fetchedAtEpochMs, nowEpochMs, CacheBounds.VENUE_DETAIL_TTL_MS)
        return CachedVenueDetailSnapshot(
            detail = parsed,
            fetchedAtEpochMs = row.fetchedAtEpochMs,
            isStale = isStale,
        )
    }

    override suspend fun countRecentVenueDetails(): Int = dao.countRecentVenues()

    override suspend fun countViewportVenues(): Int = dao.countViewportVenues()

    private fun decodeViewportMatch(
        row: CachedViewportVenueEntity,
        query: VenueBoundsQuery,
        filter: ClusterFilterOptions,
    ): Pair<VenueSummary, Long>? {
        if (!VenueDiscoveryGeometry.containsPoint(query.bounds, row.lat, row.lng)) return null
        val venue =
            runCatching { json.decodeFromString(VenueSummary.serializer(), row.payloadJson) }.getOrNull()
                ?: return null
        val excludedClosed = query.status.wireValue == null && venue.status.wireValue == "permanently_closed"
        val included =
            !excludedClosed &&
                matchesKeyword(venue, query.query) &&
                CabinetClusterEngine.computeEffectiveCabinetCount(venue, filter).included
        return if (included) venue to row.fetchedAtEpochMs else null
    }

    private fun decodeNearbyMatch(
        row: CachedViewportVenueEntity,
        query: VenueNearbyQuery,
        filter: ClusterFilterOptions,
    ): Pair<VenueSummary, Long>? {
        val distanceKm = VenueDiscoveryGeometry.haversineDistanceKm(query.lat, query.lng, row.lat, row.lng)
        if (distanceKm > query.radiusKm) return null
        val venue =
            runCatching { json.decodeFromString(VenueSummary.serializer(), row.payloadJson) }.getOrNull()
                ?: return null
        val included =
            matchesKeyword(venue, query.query) &&
                CabinetClusterEngine.computeEffectiveCabinetCount(venue, filter).included
        return if (included) venue.copy(distanceKm = distanceKm) to row.fetchedAtEpochMs else null
    }

    private fun matchesKeyword(
        venue: VenueSummary,
        query: String?,
    ): Boolean {
        if (query.isNullOrBlank()) return true
        return venue.name.contains(query, ignoreCase = true) ||
            venue.city.contains(query, ignoreCase = true) ||
            venue.address.contains(query, ignoreCase = true)
    }

    private companion object {
        val DefaultJson: Json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }
    }
}
