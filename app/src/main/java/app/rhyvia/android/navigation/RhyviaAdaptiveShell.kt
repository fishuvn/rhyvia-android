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
import app.rhyvia.android.contributions.ProblemReportDialog
import app.rhyvia.android.contributions.VenueChangeRequestDialog
import app.rhyvia.android.contributions.VenueContributionsViewModel
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.RhyviaDeepLink
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.model.VenueChangeRequestType
import app.rhyvia.android.notifications.NotificationsViewModel
import app.rhyvia.android.notifications.ProfileHubCallbacks
import app.rhyvia.android.notifications.ProfileHubState
import app.rhyvia.android.notifications.ProfileNotificationsAndContributionsScreen
import app.rhyvia.android.venue.VenueDiscoveryCallbacks
import app.rhyvia.android.venue.VenueDiscoveryScreen
import app.rhyvia.android.venue.VenueDiscoveryViewModel

/**
 * Material 3 Adaptive navigation shell:
 * - Compact phone -> bottom NavigationBar
 * - Medium / Expanded tablet -> NavigationRail / NavigationDrawer
 * - M2 wires Games Directory & Song DB; M3 wires Cabinet-Aware Map Discovery; M5-M6 remain clean placeholders.
 */
@Composable
fun RhyviaAdaptiveShell(
    environmentName: String,
    webOrigin: String,
    lastAuthCallback: AuthCallbackResult,
    modifier: Modifier = Modifier,
    catalogViewModel: CatalogViewModel = hiltViewModel(),
) {
    var selected by rememberSaveable { mutableStateOf(TopLevelDestination.MAP) }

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
            RhyviaDestinationContent(
                selected = selected,
                catalogViewModel = catalogViewModel,
                environmentName = environmentName,
                webOrigin = webOrigin,
                lastAuthCallback = lastAuthCallback,
                onNavigateToSongs = { selected = TopLevelDestination.SONGS },
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun RhyviaDestinationContent(
    selected: TopLevelDestination,
    catalogViewModel: CatalogViewModel,
    environmentName: String,
    webOrigin: String,
    lastAuthCallback: AuthCallbackResult,
    onNavigateToSongs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val catalogState by catalogViewModel.uiState.collectAsStateWithLifecycle()

    when (selected) {
        TopLevelDestination.MAP ->
            VenueDiscoveryRoute(
                games = catalogState.allGames,
                modifier = modifier,
            )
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
                            onNavigateToSongs()
                        },
                    ),
                modifier = modifier,
            )
        TopLevelDestination.SONGS ->
            SongsBrowserScreen(
                state = catalogState,
                callbacks = rememberSongsCallbacks(catalogViewModel),
                modifier = modifier,
            )
        TopLevelDestination.PROFILE ->
            ProfileHubRoute(
                onOpenDeepLink = { link ->
                    if (link is RhyviaDeepLink.Songs) onNavigateToSongs()
                },
                modifier = modifier,
            )
        else ->
            MilestonePlaceholderScreen(
                destination = selected,
                environmentName = environmentName,
                webOrigin = webOrigin,
                lastAuthCallback = lastAuthCallback,
                modifier = modifier,
            )
    }
}

@Composable
private fun ProfileHubRoute(
    onOpenDeepLink: (RhyviaDeepLink) -> Unit,
    modifier: Modifier = Modifier,
    notificationsViewModel: NotificationsViewModel = hiltViewModel(),
    contributionsViewModel: VenueContributionsViewModel = hiltViewModel(),
) {
    val notificationsState by notificationsViewModel.uiState.collectAsStateWithLifecycle()
    val pushState by notificationsViewModel.pushState.collectAsStateWithLifecycle()
    val contributionsState by contributionsViewModel.uiState.collectAsStateWithLifecycle()
    ProfileNotificationsAndContributionsScreen(
        state =
            ProfileHubState(
                notifications = notificationsState,
                push = pushState,
                contributions = contributionsState,
            ),
        callbacks =
            ProfileHubCallbacks(
                onRefreshInbox = { unreadOnly -> notificationsViewModel.refresh(unreadOnly) },
                onLoadMoreInbox = notificationsViewModel::loadMore,
                onMarkItemRead = notificationsViewModel::markRead,
                onMarkAllRead = notificationsViewModel::markAllRead,
                onOpenDeepLink = onOpenDeepLink,
                onUpdatePreferences = notificationsViewModel::updatePreferences,
                onPermissionResult = notificationsViewModel::onNotificationPermissionResult,
                onRefreshContributions = contributionsViewModel::loadHistory,
            ),
        modifier = modifier,
    )
}

@Composable
private fun VenueDiscoveryRoute(
    games: List<app.rhyvia.android.core.model.Game>,
    modifier: Modifier = Modifier,
    venueDiscoveryViewModel: VenueDiscoveryViewModel = hiltViewModel(),
    contributionsViewModel: VenueContributionsViewModel = hiltViewModel(),
) {
    val venueState by venueDiscoveryViewModel.uiState.collectAsStateWithLifecycle()
    val contribState by contributionsViewModel.uiState.collectAsStateWithLifecycle()
    var showReportDialog by rememberSaveable { mutableStateOf(false) }
    var showChangeDialog by rememberSaveable { mutableStateOf(false) }

    VenueDiscoveryScreen(
        state = venueState,
        games = games,
        callbacks = rememberVenueCallbacks(venueDiscoveryViewModel),
        cabinetConfirmStates = contribState.cabinetConfirmStates,
        onConfirmCabinetWorking = contributionsViewModel::confirmCabinetWorking,
        onOpenReportProblem = { venueId, cabinetId ->
            contributionsViewModel.startProblemReport(venueId = venueId, cabinetId = cabinetId)
            showReportDialog = true
        },
        onOpenSuggestEdit = { venueId ->
            contributionsViewModel.startVenueChange(
                VenueChangeRequestDraft(
                    requestType = VenueChangeRequestType.UPDATE_VENUE,
                    venueId = venueId,
                ),
            )
            showChangeDialog = true
        },
        modifier = modifier,
    )
    if (showReportDialog) {
        contribState.problemReportDraft?.let { draft ->
            ProblemReportDialog(
                draft = draft,
                submissionState = contribState.problemReportState,
                onUpdateDraft = contributionsViewModel::updateProblemReport,
                onSubmit = contributionsViewModel::submitProblemReport,
                onDismiss = { showReportDialog = false },
            )
        }
    }
    if (showChangeDialog) {
        contribState.venueChangeDraft?.let { draft ->
            VenueChangeRequestDialog(
                draft = draft,
                submissionState = contribState.venueChangeState,
                onUpdateDraft = contributionsViewModel::updateVenueChange,
                onSubmit = contributionsViewModel::submitVenueChange,
                onDismiss = { showChangeDialog = false },
            )
        }
    }
}

private fun rememberVenueCallbacks(viewModel: VenueDiscoveryViewModel): VenueDiscoveryCallbacks =
    VenueDiscoveryCallbacks(
        onViewportChanged = viewModel.controller::onViewportChanged,
        onSearchThisArea = viewModel.controller::searchThisArea,
        onRefresh = viewModel.controller::refresh,
        onLocateMe = viewModel.controller::locateMeOnce,
        onLocationPermissionDenied = viewModel.controller::onLocationPermissionDenied,
        onReturnToUserLocation = viewModel.controller::returnToUserLocation,
        onSetViewMode = viewModel.controller::setViewMode,
        onToggleGame = viewModel.controller::toggleGameFilter,
        onToggleVerifiedOnly = viewModel.controller::toggleVerifiedOnly,
        onToggleWorkingOnly = viewModel.controller::toggleWorkingOnly,
        onUpdateMinCabinets = viewModel.controller::updateMinCabinets,
        onUpdateStatusFilter = viewModel.controller::updateStatusFilter,
        onClearFilters = viewModel.controller::clearAllFilters,
        onSelectMarker = viewModel.controller::selectMarker,
        onSelectVenue = { venue -> viewModel.controller.selectVenue(venue, focusCamera = true) },
        onZoomIntoCluster = viewModel.controller::zoomIntoCluster,
        onDismissPreview = viewModel.controller::dismissPreview,
        onOpenDetail = { slug -> viewModel.controller.openVenueDetail(slug, forceRefresh = false) },
        onRetryDetail = { slug -> viewModel.controller.openVenueDetail(slug, forceRefresh = true) },
        onCloseDetail = viewModel.controller::closeVenueDetail,
    )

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
