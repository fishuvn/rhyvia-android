package app.rhyvia.android.catalog

import app.rhyvia.android.core.database.CachedGamesSnapshot
import app.rhyvia.android.core.database.CatalogCacheStore
import app.rhyvia.android.core.designsystem.components.DifficultyTier
import app.rhyvia.android.core.designsystem.components.classifyDifficultyTier
import app.rhyvia.android.core.designsystem.components.formatDifficultyAccessibilityLabel
import app.rhyvia.android.core.designsystem.components.formatDifficultyBadgeLabel
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.Song
import app.rhyvia.android.core.model.SongChart
import app.rhyvia.android.core.model.SongFacets
import app.rhyvia.android.core.model.SongSearchQuery
import app.rhyvia.android.core.model.SongSearchResponse
import app.rhyvia.android.core.model.SongSortOption
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.CatalogRemoteDataSource
import app.rhyvia.android.core.network.RhyviaEnvironment
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

private class FakeCatalogRemote(
    var gamesOutcome: ApiOutcome<List<Game>>,
    var songsOutcome: ApiOutcome<SongSearchResponse>,
) : CatalogRemoteDataSource {
    val recordedQueries = mutableListOf<SongSearchQuery>()

    override suspend fun fetchGames(): ApiOutcome<List<Game>> = gamesOutcome

    override suspend fun searchSongs(query: SongSearchQuery): ApiOutcome<SongSearchResponse> {
        recordedQueries.add(query)
        return songsOutcome
    }
}

private class FakeCatalogCache : CatalogCacheStore {
    var games: List<Game> = emptyList()
    var gamesCachedAt: Long? = null
    var gamesStale: Boolean = false
    val songs = LinkedHashMap<String, Song>()
    val touchedSongIds = mutableListOf<String>()

    override suspend fun readGames(nowEpochMs: Long): CachedGamesSnapshot =
        CachedGamesSnapshot(games = games, cachedAtEpochMs = gamesCachedAt, isStale = gamesStale)

    override suspend fun saveGames(
        games: List<Game>,
        fetchedAtEpochMs: Long,
        cachedAtEpochMs: Long,
    ): Boolean {
        this.games = games
        this.gamesCachedAt = cachedAtEpochMs
        this.gamesStale = false
        return true
    }

    override suspend fun upsertSongs(
        songs: List<Song>,
        accessedAtEpochMs: Long,
        fetchedAtEpochMs: Long,
    ) {
        songs.forEach { this.songs[it.id] = it }
    }

    override suspend fun touchSong(
        songId: String,
        accessedAtEpochMs: Long,
    ) {
        touchedSongIds.add(songId)
    }

    override suspend fun readSong(songId: String): Song? = songs[songId]

    override suspend fun queryCachedSongs(query: SongSearchQuery): SongSearchResponse {
        val list =
            songs.values.filter { song ->
                query.gameSlug == null || song.gameSlug == query.gameSlug
            }
        return SongSearchResponse(
            songs = list,
            totalCount = list.size,
            page = query.page,
            limit = query.limit,
            totalPages = if (list.isEmpty()) 0 else 1,
        )
    }

    override suspend fun countSongs(): Int = songs.size

    override suspend fun countCharts(): Int = songs.values.sumOf { it.charts.size }
}

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogControllerTest {
    private val env =
        RhyviaEnvironment(
            name = "staging",
            webOrigin = "https://staging.rhyvia.app",
            supabaseUrl = "https://example.supabase.co",
            supabaseAnonKey = "public-anon-key",
            oauthCallbackScheme = "rhyvia-staging",
        )

    private val sampleGames =
        listOf(
            Game("g1", "maimai-dx", "maimai DX", "maimai DX", "SEGA", sortOrder = 1),
            Game("g2", "sound-voltex", "SOUND VOLTEX", "SDVX", "KONAMI", sortOrder = 4),
        )

    private val sampleSong =
        Song(
            id = "s1",
            gameId = "g1",
            gameSlug = "maimai-dx",
            gameName = "maimai DX",
            title = "Altale",
            artist = "Sakuzyo",
            genre = "GAME & VARIETY",
            charts =
                listOf(
                    SongChart("c1", "DX", "MASTER", "13+", 13.7, "RHYVIA", 842, null),
                ),
            maxLevel = 13.7,
            minLevel = 13.7,
            totalCount = 1,
        )

    @Test
    fun `handles live load, game search, empty state, and game-to-songs navigation`() =
        runTest {
            val remote =
                FakeCatalogRemote(
                    gamesOutcome = ApiOutcome.Success(sampleGames),
                    songsOutcome =
                        ApiOutcome.Success(
                            SongSearchResponse(
                                songs = listOf(sampleSong),
                                totalCount = 1,
                                page = 1,
                                limit = 24,
                                totalPages = 1,
                                facets = SongFacets(genres = listOf("GAME & VARIETY"), versions = listOf("maimai DX")),
                            ),
                        ),
                )
            val cache = FakeCatalogCache()
            val repo = DefaultCatalogRepository(remote, cache, env)
            val controller = CatalogController(repo, backgroundScope)

            controller.loadGames()
            advanceUntilIdle()
            val loaded = controller.uiState.value.gamesState as GamesLoadState.Content
            assertThat(loaded.games).hasSize(2)
            assertThat(loaded.isOfflineFallback).isFalse()

            // Search games -> matches SDVX
            controller.updateGameSearchQuery("konami")
            val filtered = controller.uiState.value.gamesState as GamesLoadState.Content
            assertThat(filtered.games.map { it.slug }).containsExactly("sound-voltex")

            // Search games -> empty state
            controller.updateGameSearchQuery("nonexistent")
            assertThat(controller.uiState.value.gamesState).isInstanceOf(GamesLoadState.Empty::class.java)

            // Navigate from game to its songs + select song & chart
            controller.openGameSongs("maimai-dx")
            advanceUntilIdle()
            assertThat(controller.uiState.value.songQuery.gameSlug).isEqualTo("maimai-dx")
            val songsContent = controller.uiState.value.songsState as SongsLoadState.Content
            assertThat(songsContent.songs).hasSize(1)
            assertThat(controller.uiState.value.facets.genres).containsExactly("GAME & VARIETY")

            controller.selectSong(sampleSong)
            advanceUntilIdle()
            assertThat(cache.touchedSongIds).containsExactly("s1")
            controller.selectChart(sampleSong.charts.first())
            assertThat(
                controller.uiState.value.selectedChart
                    ?.id,
            ).isEqualTo("c1")
        }

    @Test
    fun `surfaces offline stale state when network fails with cached data and error state when cache is empty`() =
        runTest {
            val offlineError = AppError(CanonicalErrorCode.UNAVAILABLE, "Offline", retryable = true)
            val remote =
                FakeCatalogRemote(
                    gamesOutcome = ApiOutcome.Failure(offlineError),
                    songsOutcome = ApiOutcome.Failure(offlineError),
                )
            val cache = FakeCatalogCache()
            val repo = DefaultCatalogRepository(remote, cache, env)
            val controller = CatalogController(repo, backgroundScope)

            // Empty cache -> Error state
            controller.loadGames(forceRefresh = true)
            controller.searchSongs()
            advanceUntilIdle()
            assertThat(controller.uiState.value.gamesState).isInstanceOf(GamesLoadState.Error::class.java)
            assertThat(controller.uiState.value.songsState).isInstanceOf(SongsLoadState.Error::class.java)

            // Populate stale cache -> Offline fallback with visible stale status
            cache.games = sampleGames
            cache.gamesStale = true
            cache.songs[sampleSong.id] = sampleSong

            controller.loadGames(forceRefresh = true)
            controller.searchSongs()
            advanceUntilIdle()

            val gamesOffline = controller.uiState.value.gamesState as GamesLoadState.Content
            assertThat(gamesOffline.isOfflineFallback).isTrue()
            assertThat(gamesOffline.isStale).isTrue()
            assertThat(gamesOffline.statusNotice).contains("stale")

            val songsOffline = controller.uiState.value.songsState as SongsLoadState.Content
            assertThat(songsOffline.isOfflineFallback).isTrue()
            assertThat(songsOffline.songs).hasSize(1)

            // Pagination & filter interactions
            controller.updateSongFilters(
                SongFilterUpdate(sort = SongSortOption.LEVEL_DESC, difficulty = "MASTER"),
            )
            controller.goToPage(2)
            advanceUntilIdle()
            assertThat(remote.recordedQueries.last().page).isEqualTo(2)
            assertThat(remote.recordedQueries.last().sort).isEqualTo(SongSortOption.LEVEL_DESC)
        }

    @Test
    fun `provides WCAG non-color-only difficulty labels and semantic accessibility descriptions`() {
        assertThat(classifyDifficultyTier("BASIC")).isEqualTo(DifficultyTier.ENTRY)
        assertThat(classifyDifficultyTier("ADVANCED")).isEqualTo(DifficultyTier.INTERMEDIATE)
        assertThat(classifyDifficultyTier("EXPERT")).isEqualTo(DifficultyTier.ADVANCED)
        assertThat(classifyDifficultyTier("MASTER")).isEqualTo(DifficultyTier.EXTREME)

        assertThat(formatDifficultyBadgeLabel("MASTER", "13+", "DX")).isEqualTo("DX MASTER 13+")
        assertThat(formatDifficultyBadgeLabel("EXPERT", "12", "STD")).isEqualTo("EXPERT 12")
        assertThat(formatDifficultyAccessibilityLabel("MASTER", "13+", "DX"))
            .isEqualTo("MASTER DX chart, level 13+")
    }
}
