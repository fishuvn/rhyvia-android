package app.rhyvia.android.core.database

import androidx.room.withTransaction
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.Song
import app.rhyvia.android.core.model.SongChart
import app.rhyvia.android.core.model.SongFacets
import app.rhyvia.android.core.model.SongSearchQuery
import app.rhyvia.android.core.model.SongSearchResponse
import app.rhyvia.android.core.model.SongSortOption
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.ceil

data class CachedGamesSnapshot(
    val games: List<Game>,
    val cachedAtEpochMs: Long?,
    val isStale: Boolean,
)

interface CatalogCacheStore {
    suspend fun readGames(nowEpochMs: Long): CachedGamesSnapshot

    suspend fun saveGames(
        games: List<Game>,
        fetchedAtEpochMs: Long,
        cachedAtEpochMs: Long = fetchedAtEpochMs,
    ): Boolean

    suspend fun upsertSongs(
        songs: List<Song>,
        accessedAtEpochMs: Long,
        fetchedAtEpochMs: Long,
    )

    suspend fun touchSong(
        songId: String,
        accessedAtEpochMs: Long,
    )

    suspend fun readSong(songId: String): Song?

    suspend fun queryCachedSongs(query: SongSearchQuery): SongSearchResponse

    suspend fun countSongs(): Int

    suspend fun countCharts(): Int
}

/**
 * Room-backed transactional offline cache store enforcing:
 * - 24h Games TTL with explicit stale signaling
 * - 500-song deterministic LRU cap (`lastAccessedAtEpochMs DESC, id ASC`)
 * - SQLite ForeignKey.CASCADE ensuring zero orphaned charts on eviction
 * - Monotonic `fetchedAtEpochMs` guard preventing older responses from overwriting newer cache entries
 */
class RoomCatalogCacheStore(
    private val database: RhyviaDatabase,
) : CatalogCacheStore {
    private val dao: CacheDao = database.cacheDao()
    private val writeMutex = Mutex()

    override suspend fun readGames(nowEpochMs: Long): CachedGamesSnapshot {
        val rows = dao.getGames()
        if (rows.isEmpty()) {
            return CachedGamesSnapshot(games = emptyList(), cachedAtEpochMs = null, isStale = true)
        }
        val oldestCachedAt = rows.minOf { it.cachedAtEpochMs }
        val stale = CacheBounds.isStale(oldestCachedAt, nowEpochMs, CacheBounds.GAMES_TTL_MS)
        return CachedGamesSnapshot(
            games = rows.map { it.toDomain() },
            cachedAtEpochMs = oldestCachedAt,
            isStale = stale,
        )
    }

    override suspend fun saveGames(
        games: List<Game>,
        fetchedAtEpochMs: Long,
        cachedAtEpochMs: Long,
    ): Boolean =
        writeMutex.withLock {
            database.withTransaction {
                val existingMax = dao.getMaxGamesFetchedAt()
                if (existingMax != null && fetchedAtEpochMs < existingMax) {
                    return@withTransaction false
                }
                dao.clearGames()
                dao.upsertGames(
                    games.map { game ->
                        CachedGameEntity(
                            id = game.id,
                            slug = game.slug,
                            name = game.name,
                            shortName = game.shortName,
                            publisher = game.publisher,
                            accentColor = game.accentColor,
                            isActive = game.isActive,
                            sortOrder = game.sortOrder,
                            createdAt = game.createdAt,
                            cachedAtEpochMs = cachedAtEpochMs,
                            fetchedAtEpochMs = fetchedAtEpochMs,
                        )
                    },
                )
                true
            }
        }

    override suspend fun upsertSongs(
        songs: List<Song>,
        accessedAtEpochMs: Long,
        fetchedAtEpochMs: Long,
    ) {
        if (songs.isEmpty()) return
        writeMutex.withLock {
            database.withTransaction {
                for (song in songs) {
                    val existingFetchedAt = dao.getSongFetchedAt(song.id)
                    if (existingFetchedAt != null && fetchedAtEpochMs < existingFetchedAt) {
                        continue
                    }
                    dao.upsertSong(
                        CachedSongEntity(
                            id = song.id,
                            gameId = song.gameId,
                            gameSlug = song.gameSlug,
                            gameName = song.gameName,
                            externalId = song.externalId,
                            title = song.title,
                            artist = song.artist,
                            genre = song.genre,
                            bpmText = song.bpmText,
                            versionAdded = song.versionAdded,
                            releaseDate = song.releaseDate,
                            jacketUrl = song.jacketUrl,
                            youtubeUrl = song.youtubeUrl,
                            isLocked = song.isLocked,
                            maxLevel = song.maxLevel,
                            minLevel = song.minLevel,
                            lastAccessedAtEpochMs = accessedAtEpochMs,
                            fetchedAtEpochMs = fetchedAtEpochMs,
                        ),
                    )
                    dao.deleteChartsForSong(song.id)
                    if (song.charts.isNotEmpty()) {
                        dao.upsertCharts(
                            song.charts.map { chart ->
                                CachedSongChartEntity(
                                    id = chart.id,
                                    songId = song.id,
                                    chartType = chart.chartType,
                                    difficulty = chart.difficulty,
                                    levelDisplay = chart.levelDisplay,
                                    levelValue = chart.levelValue,
                                    noteDesigner = chart.noteDesigner,
                                    totalNotes = chart.totalNotes,
                                    youtubeUrl = chart.youtubeUrl,
                                )
                            },
                        )
                    }
                }
                dao.pruneSongsToCap(CacheBounds.MAX_CACHED_SONGS)
            }
        }
    }

    override suspend fun touchSong(
        songId: String,
        accessedAtEpochMs: Long,
    ) {
        writeMutex.withLock {
            dao.touchSong(songId, accessedAtEpochMs)
        }
    }

    override suspend fun readSong(songId: String): Song? = dao.getSongWithCharts(songId)?.toDomain()

    override suspend fun queryCachedSongs(query: SongSearchQuery): SongSearchResponse {
        val allCached = dao.getAllSongsWithCharts().map { it.toDomain() }
        return filterAndPaginateSongs(allCached, query.normalized())
    }

    override suspend fun countSongs(): Int = dao.countSongs()

    override suspend fun countCharts(): Int = dao.countCharts()
}

internal fun filterAndPaginateSongs(
    allSongs: List<Song>,
    query: SongSearchQuery,
): SongSearchResponse {
    val gameFiltered =
        if (query.gameSlug != null) {
            allSongs.filter { it.gameSlug.equals(query.gameSlug, ignoreCase = true) }
        } else {
            allSongs
        }

    val facets =
        if (query.includeFacets) {
            SongFacets(
                genres = gameFiltered.mapNotNull { it.genre.trim().takeIf(String::isNotEmpty) }.distinct().sorted(),
                versions =
                    gameFiltered
                        .mapNotNull { it.versionAdded?.trim()?.takeIf(String::isNotEmpty) }
                        .distinct()
                        .sorted(),
            )
        } else {
            null
        }

    val matched =
        gameFiltered.filter { song ->
            matchesQueryFilters(song, query)
        }

    val sorted = sortSongs(matched, query.sort)
    val totalCount = sorted.size
    val totalPages = if (totalCount == 0) 0 else ceil(totalCount.toDouble() / query.limit.toDouble()).toInt()
    val offset = ((query.page - 1) * query.limit).coerceAtLeast(0)
    val pageItems =
        if (offset >= totalCount) {
            emptyList()
        } else {
            sorted.subList(offset, (offset + query.limit).coerceAtMost(totalCount))
        }

    return SongSearchResponse(
        songs = pageItems,
        totalCount = totalCount,
        page = query.page,
        limit = query.limit,
        totalPages = totalPages,
        configured = true,
        facets = facets,
    )
}

private fun matchesQueryFilters(
    song: Song,
    query: SongSearchQuery,
): Boolean = matchesSongMetadata(song, query) && matchesChartFilters(song, query)

private fun matchesSongMetadata(
    song: Song,
    query: SongSearchQuery,
): Boolean {
    val searchText = query.query
    val genreFilter = query.genre
    val versionFilter = query.version
    val textOk =
        searchText == null ||
            song.title.contains(searchText, ignoreCase = true) ||
            song.artist.contains(searchText, ignoreCase = true) ||
            song.genre.contains(searchText, ignoreCase = true)
    val genreOk = genreFilter == null || song.genre.equals(genreFilter, ignoreCase = true)
    val versionOk = versionFilter == null || song.versionAdded.equals(versionFilter, ignoreCase = true)
    return textOk && genreOk && versionOk
}

private fun matchesChartFilters(
    song: Song,
    query: SongSearchQuery,
): Boolean {
    val difficultyFilter = query.difficulty
    val minLevelFilter = query.minLevel
    val maxLevelFilter = query.maxLevel
    val hasChartFilter = difficultyFilter != null || minLevelFilter != null || maxLevelFilter != null
    if (!hasChartFilter) return true
    return song.charts.any { chart ->
        val diffOk = difficultyFilter == null || chart.difficulty.equals(difficultyFilter, ignoreCase = true)
        val level = chart.levelValue
        val minOk = minLevelFilter == null || (level != null && level >= minLevelFilter)
        val maxOk = maxLevelFilter == null || (level != null && level <= maxLevelFilter)
        diffOk && minOk && maxOk
    }
}

private fun sortSongs(
    songs: List<Song>,
    sort: SongSortOption,
): List<Song> =
    when (sort) {
        SongSortOption.RELEASE_DATE_DESC ->
            songs.sortedWith(
                compareByDescending<Song> { it.releaseDate ?: "" }
                    .thenBy { it.title.lowercase() }
                    .thenBy { it.id },
            )
        SongSortOption.LEVEL_DESC ->
            songs.sortedWith(
                compareByDescending<Song> { it.maxLevel ?: Double.NEGATIVE_INFINITY }
                    .thenBy { it.title.lowercase() }
                    .thenBy { it.id },
            )
        SongSortOption.LEVEL_ASC ->
            songs.sortedWith(
                compareBy<Song> { it.minLevel ?: Double.POSITIVE_INFINITY }
                    .thenBy { it.title.lowercase() }
                    .thenBy { it.id },
            )
        SongSortOption.TITLE_ASC ->
            songs.sortedWith(compareBy<Song> { it.title.lowercase() }.thenBy { it.id })
    }

private fun CachedGameEntity.toDomain(): Game =
    Game(
        id = id,
        slug = slug,
        name = name,
        shortName = shortName,
        publisher = publisher,
        accentColor = accentColor,
        isActive = isActive,
        sortOrder = sortOrder,
        createdAt = createdAt,
    )

private fun CachedSongWithCharts.toDomain(): Song =
    Song(
        id = song.id,
        gameId = song.gameId,
        gameSlug = song.gameSlug,
        gameName = song.gameName,
        externalId = song.externalId,
        title = song.title,
        artist = song.artist,
        genre = song.genre,
        bpmText = song.bpmText,
        versionAdded = song.versionAdded,
        releaseDate = song.releaseDate,
        jacketUrl = song.jacketUrl,
        youtubeUrl = song.youtubeUrl,
        isLocked = song.isLocked,
        charts =
            charts
                .sortedWith(compareBy<CachedSongChartEntity> { it.levelValue ?: Double.MAX_VALUE }.thenBy { it.id })
                .map { c ->
                    SongChart(
                        id = c.id,
                        chartType = c.chartType,
                        difficulty = c.difficulty,
                        levelDisplay = c.levelDisplay,
                        levelValue = c.levelValue,
                        noteDesigner = c.noteDesigner,
                        totalNotes = c.totalNotes,
                        youtubeUrl = c.youtubeUrl,
                    )
                },
        maxLevel = song.maxLevel,
        minLevel = song.minLevel,
    )
