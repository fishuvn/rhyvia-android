package app.rhyvia.android.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.Song
import app.rhyvia.android.core.model.SongChart
import app.rhyvia.android.core.model.SongFacets
import app.rhyvia.android.core.model.SongSearchQuery
import app.rhyvia.android.core.model.SongSearchResponse
import app.rhyvia.android.core.model.SongSortOption
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

sealed interface GamesLoadState {
    data object Loading : GamesLoadState

    data class Content(
        val games: List<Game>,
        val isOfflineFallback: Boolean = false,
        val isStale: Boolean = false,
        val statusNotice: String? = null,
    ) : GamesLoadState

    data class Empty(
        val query: String,
    ) : GamesLoadState

    data class Error(
        val error: AppError,
    ) : GamesLoadState
}

sealed interface SongsLoadState {
    data object Loading : SongsLoadState

    data class Content(
        val songs: List<Song>,
        val totalCount: Int,
        val page: Int,
        val totalPages: Int,
        val isOfflineFallback: Boolean = false,
        val isStale: Boolean = false,
        val statusNotice: String? = null,
    ) : SongsLoadState

    data class Empty(
        val hasActiveFilters: Boolean,
    ) : SongsLoadState

    data class Error(
        val error: AppError,
    ) : SongsLoadState
}

data class SongFilterUpdate(
    val gameSlug: String? = null,
    val genre: String? = null,
    val difficulty: String? = null,
    val minLevel: Double? = null,
    val maxLevel: Double? = null,
    val version: String? = null,
    val sort: SongSortOption = SongSortOption.RELEASE_DATE_DESC,
)

data class GamesDirectoryCallbacks(
    val onSearchQueryChange: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onGameClick: (Game) -> Unit,
)

data class SongsBrowserCallbacks(
    val onQueryTextChange: (String) -> Unit,
    val onUpdateFilters: (SongFilterUpdate) -> Unit,
    val onSortSelect: (SongSortOption) -> Unit,
    val onClearFilters: () -> Unit,
    val onRetry: () -> Unit,
    val onGoToPage: (Int) -> Unit,
    val onSelectSong: (Song) -> Unit,
    val onClearSelectedSong: () -> Unit,
    val onSelectChart: (SongChart?) -> Unit,
    val onBrowseGames: () -> Unit = {},
)

data class CatalogUiState(
    val gameSearchQuery: String = "",
    val allGames: List<Game> = emptyList(),
    val gamesState: GamesLoadState = GamesLoadState.Loading,
    val songQuery: SongSearchQuery = SongSearchQuery(includeFacets = true),
    val facets: SongFacets = SongFacets(),
    val songsState: SongsLoadState = SongsLoadState.Loading,
    val selectedSong: Song? = null,
    val selectedChart: SongChart? = null,
)

/**
 * Pure coroutine-scoped catalog state machine shared between Android ViewModel and unit tests.
 */
class CatalogController(
    private val repository: CatalogRepository,
    private val scope: CoroutineScope,
) {
    private val _uiState = MutableStateFlow(CatalogUiState())
    val uiState: StateFlow<CatalogUiState> = _uiState.asStateFlow()

    private var gamesJob: Job? = null
    private var songsJob: Job? = null

    fun loadGames(forceRefresh: Boolean = false) {
        gamesJob?.cancel()
        gamesJob =
            scope.launch {
                _uiState.update { it.copy(gamesState = GamesLoadState.Loading) }
                when (val result = repository.loadGames(forceRefresh = forceRefresh)) {
                    is CatalogLoadResult.Live ->
                        applyGamesLoaded(
                            result.data,
                            isOffline = false,
                            isStale = false,
                            notice = null,
                        )
                    is CatalogLoadResult.Cached ->
                        applyGamesLoaded(
                            result.data,
                            isOffline = result.isOfflineFallback,
                            isStale = result.isStale,
                            notice = result.notice,
                        )
                    is CatalogLoadResult.Failure ->
                        _uiState.update { it.copy(gamesState = GamesLoadState.Error(result.error)) }
                }
            }
    }

    fun updateGameSearchQuery(query: String) {
        _uiState.update { state ->
            val filtered = filterGames(state.allGames, query)
            val nextGamesState =
                when (val current = state.gamesState) {
                    is GamesLoadState.Content ->
                        if (filtered.isEmpty()) {
                            GamesLoadState.Empty(query = query)
                        } else {
                            current.copy(games = filtered)
                        }
                    is GamesLoadState.Empty ->
                        if (filtered.isEmpty()) {
                            GamesLoadState.Empty(query = query)
                        } else {
                            GamesLoadState.Content(games = filtered)
                        }
                    else -> current
                }
            state.copy(gameSearchQuery = query, gamesState = nextGamesState)
        }
    }

    fun openGameSongs(gameSlug: String) {
        val nextQuery =
            SongSearchQuery(
                gameSlug = gameSlug,
                sort = _uiState.value.songQuery.sort,
                page = 1,
                includeFacets = true,
            )
        _uiState.update { it.copy(songQuery = nextQuery, selectedSong = null, selectedChart = null) }
        searchSongs(nextQuery)
    }

    fun searchSongs(query: SongSearchQuery = _uiState.value.songQuery) {
        songsJob?.cancel()
        val normalized = query.normalized()
        _uiState.update { it.copy(songQuery = normalized, songsState = SongsLoadState.Loading) }
        songsJob =
            scope.launch {
                when (val result = repository.searchSongs(normalized)) {
                    is CatalogLoadResult.Live ->
                        applySongsLoaded(
                            payload = result.data,
                            isOffline = false,
                            isStale = false,
                            notice = null,
                        )
                    is CatalogLoadResult.Cached ->
                        applySongsLoaded(
                            payload = result.data,
                            isOffline = result.isOfflineFallback,
                            isStale = result.isStale,
                            notice = result.notice,
                        )
                    is CatalogLoadResult.Failure ->
                        _uiState.update { it.copy(songsState = SongsLoadState.Error(result.error)) }
                }
            }
    }

    fun updateSongQueryText(text: String) {
        searchSongs(_uiState.value.songQuery.copy(query = text, page = 1))
    }

    fun updateSongFilters(update: SongFilterUpdate) {
        val gameChanged = update.gameSlug != _uiState.value.songQuery.gameSlug
        searchSongs(
            _uiState.value.songQuery.copy(
                gameSlug = update.gameSlug,
                genre = if (gameChanged) null else update.genre,
                difficulty = if (gameChanged) null else update.difficulty,
                minLevel = update.minLevel,
                maxLevel = update.maxLevel,
                version = if (gameChanged) null else update.version,
                sort = update.sort,
                page = 1,
                includeFacets =
                    gameChanged ||
                        _uiState.value.facets.genres
                            .isEmpty(),
            ),
        )
    }

    fun updateSongSort(sort: SongSortOption) {
        searchSongs(_uiState.value.songQuery.copy(sort = sort, page = 1))
    }

    fun clearSongFilters() {
        searchSongs(SongSearchQuery(includeFacets = true))
    }

    fun goToPage(page: Int) {
        if (page < 1) return
        searchSongs(_uiState.value.songQuery.copy(page = page, includeFacets = false))
    }

    fun selectSong(song: Song) {
        _uiState.update { it.copy(selectedSong = song, selectedChart = null) }
        scope.launch {
            val fresh = repository.openSong(song)
            _uiState.update { state ->
                if (state.selectedSong?.id == fresh.id) {
                    state.copy(selectedSong = fresh)
                } else {
                    state
                }
            }
        }
    }

    fun clearSelectedSong() {
        _uiState.update { it.copy(selectedSong = null, selectedChart = null) }
    }

    fun selectChart(chart: SongChart?) {
        _uiState.update { it.copy(selectedChart = chart) }
    }

    private fun applyGamesLoaded(
        games: List<Game>,
        isOffline: Boolean,
        isStale: Boolean,
        notice: String?,
    ) {
        _uiState.update { state ->
            val filtered = filterGames(games, state.gameSearchQuery)
            val nextState =
                if (filtered.isEmpty()) {
                    GamesLoadState.Empty(query = state.gameSearchQuery)
                } else {
                    GamesLoadState.Content(
                        games = filtered,
                        isOfflineFallback = isOffline,
                        isStale = isStale,
                        statusNotice = notice,
                    )
                }
            state.copy(allGames = games, gamesState = nextState)
        }
    }

    private fun applySongsLoaded(
        payload: SongSearchResponse,
        isOffline: Boolean,
        isStale: Boolean,
        notice: String?,
    ) {
        _uiState.update { state ->
            val nextFacets = payload.facets ?: state.facets
            val nextState =
                if (payload.songs.isEmpty()) {
                    SongsLoadState.Empty(hasActiveFilters = hasActiveFilters(state.songQuery))
                } else {
                    SongsLoadState.Content(
                        songs = payload.songs,
                        totalCount = payload.totalCount,
                        page = payload.page,
                        totalPages = payload.totalPages,
                        isOfflineFallback = isOffline,
                        isStale = isStale,
                        statusNotice = notice,
                    )
                }
            state.copy(facets = nextFacets, songsState = nextState)
        }
    }

    private fun filterGames(
        games: List<Game>,
        query: String,
    ): List<Game> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return games
        return games.filter { game ->
            game.name.contains(trimmed, ignoreCase = true) ||
                game.shortName.contains(trimmed, ignoreCase = true) ||
                game.publisher.contains(trimmed, ignoreCase = true) ||
                game.slug.contains(trimmed, ignoreCase = true)
        }
    }

    private fun hasActiveFilters(query: SongSearchQuery): Boolean =
        query.gameSlug != null ||
            query.query != null ||
            query.genre != null ||
            query.difficulty != null ||
            query.minLevel != null ||
            query.maxLevel != null ||
            query.version != null
}

@HiltViewModel
class CatalogViewModel
    @Inject
    constructor(
        repository: DefaultCatalogRepository,
    ) : ViewModel() {
        val controller = CatalogController(repository = repository, scope = viewModelScope)
        val uiState: StateFlow<CatalogUiState> = controller.uiState

        init {
            controller.loadGames()
            controller.searchSongs()
        }
    }
