package app.rhyvia.android.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rhyvia.android.catalog.CatalogViewModel
import app.rhyvia.android.catalog.GamesDirectoryCallbacks
import app.rhyvia.android.catalog.GamesDirectoryScreen
import app.rhyvia.android.catalog.SongsBrowserCallbacks
import app.rhyvia.android.catalog.SongsBrowserScreen
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone

/**
 * Material 3 Adaptive navigation shell:
 * - Compact phone -> bottom NavigationBar
 * - Medium / Expanded tablet -> NavigationRail / NavigationDrawer
 * - M2 wires Games Directory and Song & Chart DB; M3-M6 remain clean milestone placeholders.
 */
@Composable
fun RhyviaAdaptiveShell(
    environmentName: String,
    webOrigin: String,
    lastAuthCallback: AuthCallbackResult,
    modifier: Modifier = Modifier,
    catalogViewModel: CatalogViewModel = hiltViewModel(),
) {
    var selected by rememberSaveable { mutableStateOf(TopLevelDestination.GAMES) }
    val catalogState by catalogViewModel.uiState.collectAsStateWithLifecycle()

    NavigationSuiteScaffold(
        modifier = modifier,
        navigationSuiteItems = {
            TopLevelDestination.entries.forEach { destination ->
                item(
                    selected = selected == destination,
                    onClick = { selected = destination },
                    icon = { Icon(imageVector = destination.icon, contentDescription = destination.label) },
                    label = { Text(destination.label) },
                )
            }
        },
    ) {
        Scaffold { innerPadding ->
            when (selected) {
                TopLevelDestination.GAMES ->
                    GamesDirectoryScreen(
                        searchQuery = catalogState.gameSearchQuery,
                        state = catalogState.gamesState,
                        callbacks =
                            GamesDirectoryCallbacks(
                                onSearchQueryChange = catalogViewModel.controller::updateGameSearchQuery,
                                onRefresh = { catalogViewModel.controller.loadGames(forceRefresh = true) },
                                onGameClick = { game ->
                                    catalogViewModel.controller.openGameSongs(game.slug)
                                    selected = TopLevelDestination.SONGS
                                },
                            ),
                        modifier = Modifier.padding(innerPadding),
                    )
                TopLevelDestination.SONGS ->
                    SongsBrowserScreen(
                        state = catalogState,
                        callbacks = rememberSongsCallbacks(catalogViewModel),
                        modifier = Modifier.padding(innerPadding),
                    )
                else ->
                    MilestonePlaceholderScreen(
                        destination = selected,
                        environmentName = environmentName,
                        webOrigin = webOrigin,
                        lastAuthCallback = lastAuthCallback,
                        modifier = Modifier.padding(innerPadding),
                    )
            }
        }
    }
}

private fun rememberSongsCallbacks(viewModel: CatalogViewModel): SongsBrowserCallbacks =
    SongsBrowserCallbacks(
        onQueryTextChange = viewModel.controller::updateSongQueryText,
        onUpdateFilters = viewModel.controller::updateSongFilters,
        onSortSelect = viewModel.controller::updateSongSort,
        onClearFilters = viewModel.controller::clearSongFilters,
        onRetry = { viewModel.controller.searchSongs() },
        onGoToPage = viewModel.controller::goToPage,
        onSelectSong = viewModel.controller::selectSong,
        onClearSelectedSong = viewModel.controller::clearSelectedSong,
        onSelectChart = viewModel.controller::selectChart,
    )

@Composable
private fun MilestonePlaceholderScreen(
    destination: TopLevelDestination,
    environmentName: String,
    webOrigin: String,
    lastAuthCallback: AuthCallbackResult,
    modifier: Modifier = Modifier,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier.fillMaxSize().padding(20.dp),
    ) {
        Text(
            text = "RHYVIA · ${destination.label}",
            style = MaterialTheme.typography.headlineMedium,
        )
        StatusPill(
            label = "M1 Foundation · ${destination.milestoneTarget} Feature Target",
            tone = StatusTone.HEALTHY,
        )
        Card {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Text(
                    text = "Environment: $environmentName ($webOrigin)",
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    text = "Auth callback state: ${lastAuthCallback::class.simpleName}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text =
                        "Full ${destination.label} flows are intentionally scheduled for " +
                            "${destination.milestoneTarget}.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
