package app.rhyvia.android.venue

import app.rhyvia.android.core.database.VenueCacheStore
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.MapStylesConfig
import app.rhyvia.android.core.model.PublicVenueDetailResponse
import app.rhyvia.android.core.model.VenueBoundsQuery
import app.rhyvia.android.core.model.VenueNearbyQuery
import app.rhyvia.android.core.model.VenueSummary
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.MetaApiClient
import app.rhyvia.android.core.network.VenueRemoteDataSource
import javax.inject.Inject
import javax.inject.Singleton

sealed interface VenueListLoadResult {
    data class Live(
        val venues: List<VenueSummary>,
        val totalInBounds: Int?,
        val truncated: Boolean,
        val fetchedAtEpochMs: Long,
        val cacheMaxAgeSeconds: Int?,
    ) : VenueListLoadResult

    data object Unconfigured : VenueListLoadResult

    data class CachedFallback(
        val venues: List<VenueSummary>,
        val isStale: Boolean,
        val notice: String,
        val error: AppError,
    ) : VenueListLoadResult

    data class Failure(
        val error: AppError,
    ) : VenueListLoadResult
}

sealed interface VenueDetailLoadResult {
    data class Live(
        val detail: PublicVenueDetailResponse,
        val fetchedAtEpochMs: Long,
    ) : VenueDetailLoadResult

    data class Cached(
        val detail: PublicVenueDetailResponse,
        val isStale: Boolean,
        val isOfflineFallback: Boolean,
        val notice: String? = null,
        val error: AppError? = null,
    ) : VenueDetailLoadResult

    data class Failure(
        val error: AppError,
    ) : VenueDetailLoadResult
}

interface VenueRepository {
    suspend fun loadMapStyles(): MapStylesConfig

    suspend fun loadVenuesInBounds(query: VenueBoundsQuery): VenueListLoadResult

    suspend fun loadNearbyVenues(query: VenueNearbyQuery): VenueListLoadResult

    suspend fun loadVenueDetail(
        slug: String,
        forceRefresh: Boolean = false,
    ): VenueDetailLoadResult
}

@Singleton
class DefaultVenueRepository
    @Inject
    constructor(
        private val remote: VenueRemoteDataSource,
        private val cache: VenueCacheStore,
        private val metaApiClient: MetaApiClient,
    ) : VenueRepository {
        var clockEpochMs: () -> Long = { System.currentTimeMillis() }

        override suspend fun loadMapStyles(): MapStylesConfig =
            when (val outcome = metaApiClient.fetchMeta()) {
                is ApiOutcome.Success -> outcome.data.mapStyles
                is ApiOutcome.Failure -> DEFAULT_MAP_STYLES
            }

        override suspend fun loadVenuesInBounds(query: VenueBoundsQuery): VenueListLoadResult {
            val normalized = query.normalized()
            val requestTs = clockEpochMs()

            return when (val outcome = remote.fetchVenuesInBounds(normalized)) {
                is ApiOutcome.Success -> {
                    val payload = outcome.data.payload
                    if (!payload.configured) {
                        return VenueListLoadResult.Unconfigured
                    }
                    if (payload.venues.isNotEmpty()) {
                        cache.saveViewportVenues(
                            venues = payload.venues,
                            accessedAtEpochMs = clockEpochMs(),
                            fetchedAtEpochMs = requestTs,
                        )
                    }
                    VenueListLoadResult.Live(
                        venues = payload.venues,
                        totalInBounds = payload.meta.totalInBounds.coerceAtLeast(payload.venues.size),
                        truncated = payload.meta.truncated,
                        fetchedAtEpochMs = requestTs,
                        cacheMaxAgeSeconds = outcome.data.cacheMaxAgeSeconds,
                    )
                }
                is ApiOutcome.Failure -> {
                    val skipOfflineCache =
                        outcome.error.code == CanonicalErrorCode.RATE_LIMITED ||
                            outcome.error.code == CanonicalErrorCode.VALIDATION_ERROR
                    if (skipOfflineCache) {
                        return VenueListLoadResult.Failure(outcome.error)
                    }
                    val cached = cache.queryViewportVenues(normalized, nowEpochMs = clockEpochMs())
                    if (cached.venues.isNotEmpty()) {
                        VenueListLoadResult.CachedFallback(
                            venues = cached.venues,
                            isStale = true,
                            notice = "Showing cached venues (${cached.venues.size} in area). Refresh failed.",
                            error = outcome.error,
                        )
                    } else {
                        VenueListLoadResult.Failure(outcome.error)
                    }
                }
            }
        }

        override suspend fun loadNearbyVenues(query: VenueNearbyQuery): VenueListLoadResult {
            val normalized = query.normalized()
            val requestTs = clockEpochMs()

            return when (val outcome = remote.fetchNearbyVenues(normalized)) {
                is ApiOutcome.Success -> {
                    val payload = outcome.data.payload
                    if (!payload.configured) {
                        return VenueListLoadResult.Unconfigured
                    }
                    if (payload.venues.isNotEmpty()) {
                        cache.saveViewportVenues(
                            venues = payload.venues,
                            accessedAtEpochMs = clockEpochMs(),
                            fetchedAtEpochMs = requestTs,
                        )
                    }
                    VenueListLoadResult.Live(
                        venues = payload.venues,
                        totalInBounds = null,
                        truncated = false,
                        fetchedAtEpochMs = requestTs,
                        cacheMaxAgeSeconds = outcome.data.cacheMaxAgeSeconds,
                    )
                }
                is ApiOutcome.Failure -> {
                    val skipOfflineCache =
                        outcome.error.code == CanonicalErrorCode.RATE_LIMITED ||
                            outcome.error.code == CanonicalErrorCode.VALIDATION_ERROR
                    if (skipOfflineCache) {
                        return VenueListLoadResult.Failure(outcome.error)
                    }
                    val cached = cache.queryNearbyVenues(normalized, nowEpochMs = clockEpochMs())
                    if (cached.venues.isNotEmpty()) {
                        VenueListLoadResult.CachedFallback(
                            venues = cached.venues,
                            isStale = true,
                            notice = "Showing cached nearby venues (${cached.venues.size}). Refresh failed.",
                            error = outcome.error,
                        )
                    } else {
                        VenueListLoadResult.Failure(outcome.error)
                    }
                }
            }
        }

        override suspend fun loadVenueDetail(
            slug: String,
            forceRefresh: Boolean,
        ): VenueDetailLoadResult {
            val now = clockEpochMs()
            val cached = cache.readVenueDetail(slug, nowEpochMs = now)
            if (!forceRefresh && cached != null && !cached.isStale) {
                return VenueDetailLoadResult.Cached(
                    detail = cached.detail,
                    isStale = false,
                    isOfflineFallback = false,
                )
            }

            val requestTs = clockEpochMs()
            return when (val outcome = remote.fetchVenueDetail(slug)) {
                is ApiOutcome.Success -> {
                    val detail = outcome.data.payload
                    cache.saveVenueDetail(
                        detail = detail,
                        viewedAtEpochMs = clockEpochMs(),
                        fetchedAtEpochMs = requestTs,
                    )
                    VenueDetailLoadResult.Live(
                        detail = detail,
                        fetchedAtEpochMs = requestTs,
                    )
                }
                is ApiOutcome.Failure -> {
                    if (cached != null) {
                        VenueDetailLoadResult.Cached(
                            detail = cached.detail,
                            isStale = true,
                            isOfflineFallback = true,
                            notice = "Showing cached venue details while offline or rate-limited.",
                            error = outcome.error,
                        )
                    } else {
                        VenueDetailLoadResult.Failure(outcome.error)
                    }
                }
            }
        }

        companion object {
            val DEFAULT_MAP_STYLES =
                MapStylesConfig(
                    light = "https://tiles.openfreemap.org/styles/liberty",
                    dark = "https://tiles.openfreemap.org/styles/dark",
                )
        }
    }
