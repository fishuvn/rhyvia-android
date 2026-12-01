package app.rhyvia.android.catalog

import app.rhyvia.android.core.database.CatalogCacheStore
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalGamesCatalog
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.Song
import app.rhyvia.android.core.model.SongSearchQuery
import app.rhyvia.android.core.model.SongSearchResponse
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.CatalogRemoteDataSource
import app.rhyvia.android.core.network.RhyviaEnvironment
import javax.inject.Inject
import javax.inject.Singleton

sealed interface CatalogLoadResult<out T> {
    data class Live<T>(
        val data: T,
    ) : CatalogLoadResult<T>

    data class Cached<T>(
        val data: T,
        val isStale: Boolean,
        val isOfflineFallback: Boolean,
        val notice: String? = null,
    ) : CatalogLoadResult<T>

    data class Failure(
        val error: AppError,
    ) : CatalogLoadResult<Nothing>
}

interface CatalogRepository {
    suspend fun loadGames(forceRefresh: Boolean = false): CatalogLoadResult<List<Game>>

    suspend fun searchSongs(query: SongSearchQuery): CatalogLoadResult<SongSearchResponse>

    suspend fun openSong(song: Song): Song
}

@Singleton
class DefaultCatalogRepository
    @Inject
    constructor(
        private val remote: CatalogRemoteDataSource,
        private val cache: CatalogCacheStore,
        private val environment: RhyviaEnvironment,
    ) : CatalogRepository {
        var clockEpochMs: () -> Long = { System.currentTimeMillis() }

        override suspend fun loadGames(forceRefresh: Boolean): CatalogLoadResult<List<Game>> {
            val now = clockEpochMs()
            val cached = cache.readGames(nowEpochMs = now)
            if (!forceRefresh && cached.games.isNotEmpty() && !cached.isStale) {
                return CatalogLoadResult.Cached(
                    data = cached.games,
                    isStale = false,
                    isOfflineFallback = false,
                )
            }

            if (!environment.isSupabaseConfigured) {
                val fallbackGames = cached.games.ifEmpty { CanonicalGamesCatalog.defaultGames }
                return CatalogLoadResult.Cached(
                    data = fallbackGames,
                    isStale = true,
                    isOfflineFallback = true,
                    notice = "Showing canonical game directory while backend environment is unconfigured.",
                )
            }

            val requestTimestamp = clockEpochMs()
            return when (val outcome = remote.fetchGames()) {
                is ApiOutcome.Success -> {
                    val games = outcome.data
                    if (games.isNotEmpty()) {
                        cache.saveGames(
                            games = games,
                            fetchedAtEpochMs = requestTimestamp,
                            cachedAtEpochMs = clockEpochMs(),
                        )
                    }
                    CatalogLoadResult.Live(games)
                }
                is ApiOutcome.Failure -> {
                    if (cached.games.isNotEmpty()) {
                        CatalogLoadResult.Cached(
                            data = cached.games,
                            isStale = cached.isStale,
                            isOfflineFallback = true,
                            notice =
                                if (cached.isStale) {
                                    "Offline — showing stale cached games (older than 24h)."
                                } else {
                                    "Offline — showing cached games."
                                },
                        )
                    } else {
                        CatalogLoadResult.Failure(outcome.error)
                    }
                }
            }
        }

        override suspend fun searchSongs(query: SongSearchQuery): CatalogLoadResult<SongSearchResponse> {
            val normalized = query.normalized()
            val requestTimestamp = clockEpochMs()

            return when (val outcome = remote.searchSongs(normalized)) {
                is ApiOutcome.Success -> {
                    val payload = outcome.data
                    if (payload.songs.isNotEmpty()) {
                        cache.upsertSongs(
                            songs = payload.songs,
                            accessedAtEpochMs = clockEpochMs(),
                            fetchedAtEpochMs = requestTimestamp,
                        )
                    }
                    CatalogLoadResult.Live(payload)
                }
                is ApiOutcome.Failure -> {
                    val offlineResponse = cache.queryCachedSongs(normalized)
                    if (offlineResponse.songs.isNotEmpty()) {
                        CatalogLoadResult.Cached(
                            data = offlineResponse,
                            isStale = true,
                            isOfflineFallback = true,
                            notice = "Offline — showing cached songs (${offlineResponse.totalCount} matched locally).",
                        )
                    } else {
                        CatalogLoadResult.Failure(outcome.error)
                    }
                }
            }
        }

        override suspend fun openSong(song: Song): Song {
            val now = clockEpochMs()
            cache.touchSong(songId = song.id, accessedAtEpochMs = now)
            return cache.readSong(song.id) ?: song
        }
    }
