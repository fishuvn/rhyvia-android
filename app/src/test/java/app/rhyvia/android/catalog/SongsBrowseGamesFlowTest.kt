package app.rhyvia.android.catalog

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.rhyvia.android.core.designsystem.theme.RhyviaTheme
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.Song
import app.rhyvia.android.core.model.SongSearchQuery
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class SongsBrowseGamesFlowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleCatalogState(): CatalogUiState {
        val games =
            listOf(
                Game("g1", "maimai-dx", "maimai DX", "maimai", "SEGA", sortOrder = 1),
                Game("g2", "chunithm", "CHUNITHM", "CHUNI", "SEGA", sortOrder = 2),
            )
        val song =
            Song(
                id = "s1",
                gameId = "g1",
                gameSlug = "maimai-dx",
                gameName = "maimai DX",
                title = "PANDORA PARADOXXX",
                artist = "削除",
                genre = "Original",
            )
        return CatalogUiState(
            allGames = games,
            gamesState = GamesLoadState.Content(games = games),
            songsState = SongsLoadState.Content(songs = listOf(song), totalCount = 1, page = 1, totalPages = 1),
        )
    }

    private fun noopSongsCallbacks(onBrowseGames: () -> Unit): SongsBrowserCallbacks =
        SongsBrowserCallbacks(
            onQueryTextChange = {},
            onUpdateFilters = {},
            onSortSelect = {},
            onClearFilters = {},
            onRetry = {},
            onGoToPage = {},
            onSelectSong = {},
            onClearSelectedSong = {},
            onSelectChart = {},
            onBrowseGames = onBrowseGames,
        )

    @Test
    fun `navigates from Songs to Browse Games and filters songs by selected game`() {
        var showGames by mutableStateOf(false)
        var selectedGameSlug: String? = null
        var uiState by mutableStateOf(sampleCatalogState())

        composeRule.setContent {
            RhyviaTheme {
                if (showGames) {
                    GamesDirectoryScreen(
                        searchQuery = uiState.gameSearchQuery,
                        state = uiState.gamesState,
                        onBack = { showGames = false },
                        callbacks =
                            GamesDirectoryCallbacks(
                                onSearchQueryChange = {},
                                onRefresh = {},
                                onGameClick = { game ->
                                    selectedGameSlug = game.slug
                                    uiState = uiState.copy(songQuery = SongSearchQuery(gameSlug = game.slug))
                                    showGames = false
                                },
                            ),
                    )
                } else {
                    SongsBrowserScreen(
                        state = uiState,
                        callbacks = noopSongsCallbacks(onBrowseGames = { showGames = true }),
                    )
                }
            }
        }

        composeRule.onNodeWithText("Browse Games").performClick()
        composeRule.onNodeWithText("maimai DX").assertIsDisplayed()
        composeRule.onNodeWithText("maimai DX").performClick()

        assertThat(selectedGameSlug).isEqualTo("maimai-dx")
        composeRule.onNodeWithText("Game: maimai-dx").assertIsDisplayed()
        composeRule.onNodeWithText("PANDORA PARADOXXX").assertIsDisplayed()
    }

    @Test
    fun `empty catalog keeps discovery and refresh accessible without warning about filters`() {
        var opened = false
        var refreshed = false
        val callbacks = noopSongsCallbacks { opened = true }.copy(onRetry = { refreshed = true })
        composeRule.setContent {
            RhyviaTheme {
                SongsBrowserScreen(
                    state = sampleCatalogState().copy(songsState = SongsLoadState.Empty(hasActiveFilters = false)),
                    callbacks = callbacks,
                )
            }
        }

        composeRule.onNodeWithText("No songs yet").assertIsDisplayed()
        composeRule.onNodeWithText("Clear filters").assertDoesNotExist()
        composeRule.onNodeWithText("Refresh").performClick()
        composeRule.onNodeWithText("Browse Games").performClick()
        assertThat(refreshed).isTrue()
        assertThat(opened).isTrue()
    }
}
