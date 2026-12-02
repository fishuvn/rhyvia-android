package app.rhyvia.android.venue

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rhyvia.android.contributions.CabinetConfirmState
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.VenueStatusFilter

private val MIN_CABINET_CHOICES = listOf(0, 2, 5, 10)

@Suppress("LongParameterList")
@Composable
fun VenueDiscoveryScreen(
    state: VenueDiscoveryUiState,
    games: List<Game>,
    callbacks: VenueDiscoveryCallbacks,
    modifier: Modifier = Modifier,
    cabinetConfirmStates: Map<String, CabinetConfirmState> = emptyMap(),
    onConfirmCabinetWorking: ((String) -> Unit)? = null,
    onOpenReportProblem: ((String, String?) -> Unit)? = null,
    onOpenSuggestEdit: ((String) -> Unit)? = null,
    photoUploadHost: VenuePhotoUploadHost? = null,
    mapContent: @Composable (Modifier) -> Unit = { mapModifier ->
        RhyviaMapLibreView(
            markers = state.clusterOutput.markers,
            selectedMarkerId = state.selectedMarkerId,
            mapStyles = state.mapStyles,
            userLocation = state.userLocation,
            cameraCommand = state.cameraCommand,
            onSelectMarker = callbacks.onSelectMarker,
            onViewportChanged = callbacks.onViewportChanged,
            modifier = mapModifier,
        )
    },
) {
    val permissionLauncher = rememberLocationPermissionLauncher(callbacks)
    val gameNameMap = games.associate { it.slug.lowercase() to it.shortName }
    val activeGameNames = state.selectedGameSlugs.map { slug -> gameNameMap[slug.lowercase()] ?: slug }

    Column(modifier = modifier.fillMaxSize()) {
        VenueDiscoveryTopBar(
            state = state,
            onToggleViewMode = {
                val next =
                    if (state.viewMode == DiscoveryViewMode.MAP) DiscoveryViewMode.LIST else DiscoveryViewMode.MAP
                callbacks.onSetViewMode(next)
            },
            onLocateClick = {
                permissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                    ),
                )
            },
            onRefresh = callbacks.onRefresh,
        )
        VenueFilterStrip(state = state, games = games, callbacks = callbacks)
        VenueStatusBanners(state = state, onRetry = callbacks.onRefresh)
        VenueDiscoveryBody(
            state = state,
            activeGameNames = activeGameNames,
            callbacks = callbacks,
            mapContent = mapContent,
            modifier = Modifier.weight(1f),
        )
        if (state.detailSheetState !is VenueDetailSheetState.Closed) {
            VenueDetailPanel(
                state = state.detailSheetState,
                onRetry = callbacks.onRetryDetail,
                onClose = callbacks.onCloseDetail,
                cabinetConfirmStates = cabinetConfirmStates,
                onConfirmCabinetWorking = onConfirmCabinetWorking,
                onOpenReportProblem = onOpenReportProblem,
                onOpenSuggestEdit = onOpenSuggestEdit,
                photoUploadHost = photoUploadHost,
                modifier = Modifier.padding(12.dp),
            )
        }
    }
}

@Composable
private fun rememberLocationPermissionLauncher(callbacks: VenueDiscoveryCallbacks) =
    rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val granted =
            grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            callbacks.onLocateMe()
        } else {
            callbacks.onLocationPermissionDenied()
        }
    }

@Composable
private fun VenueDiscoveryBody(
    state: VenueDiscoveryUiState,
    activeGameNames: List<String>,
    callbacks: VenueDiscoveryCallbacks,
    mapContent: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state.viewMode == DiscoveryViewMode.LIST) {
        VenueListPanel(
            state = state,
            activeGameNames = activeGameNames,
            callbacks = callbacks,
            modifier = modifier,
        )
    } else {
        VenueMapContentRegion(
            state = state,
            activeGameNames = activeGameNames,
            callbacks = callbacks,
            mapContent = mapContent,
            modifier = modifier,
        )
    }
}

@Composable
private fun VenueDiscoveryTopBar(
    state: VenueDiscoveryUiState,
    onToggleViewMode: () -> Unit,
    onLocateClick: () -> Unit,
    onRefresh: () -> Unit,
) {
    Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .semantics { liveRegion = LiveRegionMode.Polite },
            ) {
                Text(
                    text = "Arcade Map",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                val summary =
                    buildString {
                        append("${state.clusterOutput.totalCabinets} cabs · ${state.clusterOutput.totalVenues} venues")
                        if (state.clusterOutput.unknownInventoryVenueCount > 0) {
                            append(" · ${state.clusterOutput.unknownInventoryVenueCount} unknown")
                        }
                    }
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            VenueTopBarActions(
                state = state,
                onLocateClick = onLocateClick,
                onRefresh = onRefresh,
                onToggleViewMode = onToggleViewMode,
            )
        }
    }
}

@Composable
private fun VenueTopBarActions(
    state: VenueDiscoveryUiState,
    onLocateClick: () -> Unit,
    onRefresh: () -> Unit,
    onToggleViewMode: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = onLocateClick,
            enabled = !state.isLocating,
            modifier = Modifier.size(48.dp),
        ) {
            if (state.isLocating) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp))
            } else {
                Icon(imageVector = Icons.Outlined.MyLocation, contentDescription = "Locate Me")
            }
        }
        IconButton(
            onClick = onRefresh,
            enabled = !state.isLoading && !state.isUnconfigured,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(imageVector = Icons.Outlined.Refresh, contentDescription = "Refresh venues")
        }
        OutlinedButton(
            onClick = onToggleViewMode,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            val isMap = state.viewMode == DiscoveryViewMode.MAP
            Icon(
                imageVector = if (isMap) Icons.AutoMirrored.Outlined.List else Icons.Outlined.Map,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text(if (isMap) " List" else " Map")
        }
    }
}

@Composable
private fun VenueFilterStrip(
    state: VenueDiscoveryUiState,
    games: List<Game>,
    callbacks: VenueDiscoveryCallbacks,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    ) {
        GameFilterChipsRow(
            games = games,
            selectedGameSlugs = state.selectedGameSlugs,
            onToggleGame = callbacks.onToggleGame,
        )
        InventoryFilterChipsRow(
            state = state,
            callbacks = callbacks,
        )
    }
}

@Composable
private fun GameFilterChipsRow(
    games: List<Game>,
    selectedGameSlugs: List<String>,
    onToggleGame: (String) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(games, key = { it.slug }) { game ->
            val selected = selectedGameSlugs.contains(game.slug.lowercase())
            FilterChip(
                selected = selected,
                onClick = { onToggleGame(game.slug) },
                label = { Text(game.shortName) },
                trailingIcon =
                    if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove ${game.shortName} filter",
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    } else {
                        null
                    },
            )
        }
    }
}

@Composable
private fun InventoryFilterChipsRow(
    state: VenueDiscoveryUiState,
    callbacks: VenueDiscoveryCallbacks,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item {
            FilterChip(
                selected = state.verifiedOnly,
                onClick = callbacks.onToggleVerifiedOnly,
                label = { Text("Verified only") },
            )
        }
        item {
            FilterChip(
                selected = state.workingOnly,
                onClick = callbacks.onToggleWorkingOnly,
                label = { Text("Working only") },
            )
        }
        item {
            val nextMin =
                MIN_CABINET_CHOICES[
                    (MIN_CABINET_CHOICES.indexOf(state.minCabinets) + 1) % MIN_CABINET_CHOICES.size,
                ]
            FilterChip(
                selected = state.minCabinets > 0,
                onClick = { callbacks.onUpdateMinCabinets(nextMin) },
                label = {
                    Text(if (state.minCabinets > 0) "${state.minCabinets}+ cabs" else "Min cabs")
                },
            )
        }
        item {
            val statuses = VenueStatusFilter.entries
            val nextStatus = statuses[(statuses.indexOf(state.statusFilter) + 1) % statuses.size]
            FilterChip(
                selected = state.statusFilter != VenueStatusFilter.OPEN_AND_TEMP_CLOSED,
                onClick = { callbacks.onUpdateStatusFilter(nextStatus) },
                label = { Text(state.statusFilter.label) },
            )
        }
        if (state.hasActiveFilters) {
            item {
                TextButton(onClick = callbacks.onClearFilters) {
                    Text("Clear filters")
                }
            }
        }
    }
}

@Composable
private fun VenueStatusBanners(
    state: VenueDiscoveryUiState,
    onRetry: () -> Unit,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        if (state.isUnconfigured) {
            StatusPill(
                label = "Backend environment unconfigured — live venue search disabled",
                tone = StatusTone.WARNING,
            )
        }
        if (state.truncated) {
            val totalNote = state.totalInBounds?.let { " of $it" }.orEmpty()
            StatusPill(
                label = "Showing ${state.rawVenues.size}$totalNote venues — zoom in to load all results",
                tone = StatusTone.WARNING,
            )
        }
        if (state.isStaleData || state.isOfflineFallback) {
            StatusPill(
                label = state.statusNotice ?: "Showing stale cached venues",
                tone = StatusTone.WARNING,
            )
        }
        state.locationNotice?.let { notice ->
            StatusPill(label = notice, tone = StatusTone.WARNING)
        }
        state.error?.let { err ->
            val label =
                if (err.code == CanonicalErrorCode.RATE_LIMITED) {
                    val wait = err.retryAfterSeconds?.let { " Retry in ${it}s." }.orEmpty()
                    "Rate limit reached (429).$wait"
                } else {
                    err.message
                }
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                StatusPill(label = label, tone = StatusTone.CRITICAL, modifier = Modifier.weight(1f))
                TextButton(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

@Composable
private fun VenueMapContentRegion(
    state: VenueDiscoveryUiState,
    activeGameNames: List<String>,
    callbacks: VenueDiscoveryCallbacks,
    mapContent: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth()) {
        mapContent(Modifier.fillMaxSize())
        if (state.userLocation != null && state.selectedVenue == null && state.selectedCluster == null) {
            ReturnToLocationButton(
                onClick = callbacks.onReturnToUserLocation,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            )
        }
        VenueActivePreviewHost(
            state = state,
            activeGameNames = activeGameNames,
            callbacks = callbacks,
            modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
        )
        VenueMapTopOverlay(
            state = state,
            onSearchThisArea = callbacks.onSearchThisArea,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
        )
    }
}

@Composable
private fun VenueMapTopOverlay(
    state: VenueDiscoveryUiState,
    onSearchThisArea: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier,
    ) {
        if (state.areaDirty && !state.isUnconfigured) {
            Button(
                onClick = onSearchThisArea,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text("  Search this area")
            }
        }
        if (state.isLoading) {
            StatusPill(label = "Updating venues...", tone = StatusTone.HEALTHY)
        }
    }
}

@Composable
private fun ReturnToLocationButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = onClick,
        modifier =
            modifier
                .heightIn(min = 48.dp)
                .semantics { contentDescription = "Return map to my location" },
    ) {
        Icon(
            imageVector = Icons.Outlined.MyLocation,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Text("  My location")
    }
}

@Composable
private fun VenueActivePreviewHost(
    state: VenueDiscoveryUiState,
    activeGameNames: List<String>,
    callbacks: VenueDiscoveryCallbacks,
    modifier: Modifier = Modifier,
) {
    val selectedVenue = state.selectedVenue
    val selectedCluster = state.selectedCluster
    if (selectedVenue != null) {
        VenuePreviewSheetCard(
            venue = selectedVenue,
            state = state,
            activeGameNames = activeGameNames,
            callbacks = callbacks,
            modifier = modifier,
        )
    } else if (selectedCluster != null) {
        ClusterPreviewSheetCard(
            cluster = selectedCluster,
            members = state.selectedClusterMembers,
            filter = state.activeFilterOptions,
            activeGameNames = activeGameNames,
            truncated = state.truncated,
            totalInBounds = state.totalInBounds,
            onSelectVenue = callbacks.onSelectVenue,
            onZoomIntoCluster = callbacks.onZoomIntoCluster,
            onDismiss = callbacks.onDismissPreview,
            modifier = modifier,
        )
    }
}
