package app.rhyvia.android.venue

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CabinetClusterEngine
import app.rhyvia.android.core.model.ClusterBounds
import app.rhyvia.android.core.model.ClusterFilterOptions
import app.rhyvia.android.core.model.ClusterInput
import app.rhyvia.android.core.model.ClusterMarker
import app.rhyvia.android.core.model.ClusterOutput
import app.rhyvia.android.core.model.GroupClusterMarker
import app.rhyvia.android.core.model.MapStylesConfig
import app.rhyvia.android.core.model.PublicVenueDetailResponse
import app.rhyvia.android.core.model.VenueBoundsQuery
import app.rhyvia.android.core.model.VenueClusterMarker
import app.rhyvia.android.core.model.VenueDiscoveryGeometry
import app.rhyvia.android.core.model.VenueNearbyQuery
import app.rhyvia.android.core.model.VenueStatusFilter
import app.rhyvia.android.core.model.VenueSummary
import app.rhyvia.android.core.model.ViewportBounds
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class DiscoveryViewMode {
    MAP,
    LIST,
}

enum class DiscoverySearchMode {
    BOUNDS,
    NEARBY,
}

data class MapViewportSnapshot(
    val bounds: ViewportBounds,
    val zoom: Double,
    val userInitiated: Boolean,
)

data class MapCameraCommand(
    val lat: Double,
    val lng: Double,
    val zoom: Double,
    val bounds: ClusterBounds? = null,
    val nonce: Long,
)

sealed interface VenueDetailSheetState {
    data object Closed : VenueDetailSheetState

    data class Loading(
        val slug: String,
    ) : VenueDetailSheetState

    data class Loaded(
        val detail: PublicVenueDetailResponse,
        val isStale: Boolean = false,
        val notice: String? = null,
    ) : VenueDetailSheetState

    data class Error(
        val slug: String,
        val error: AppError,
    ) : VenueDetailSheetState
}

data class VenueDiscoveryCallbacks(
    val onViewportChanged: (MapViewportSnapshot) -> Unit,
    val onSearchThisArea: () -> Unit,
    val onRefresh: () -> Unit,
    val onLocateMe: () -> Unit,
    val onLocationPermissionDenied: () -> Unit,
    val onReturnToUserLocation: () -> Unit,
    val onSetViewMode: (DiscoveryViewMode) -> Unit,
    val onToggleGame: (String) -> Unit,
    val onToggleVerifiedOnly: () -> Unit,
    val onToggleWorkingOnly: () -> Unit,
    val onUpdateMinCabinets: (Int) -> Unit,
    val onUpdateStatusFilter: (VenueStatusFilter) -> Unit,
    val onClearFilters: () -> Unit,
    val onSelectMarker: (ClusterMarker?) -> Unit,
    val onSelectVenue: (VenueSummary) -> Unit,
    val onZoomIntoCluster: (GroupClusterMarker) -> Unit,
    val onDismissPreview: () -> Unit,
    val onOpenDetail: (String) -> Unit,
    val onRetryDetail: (String) -> Unit,
    val onCloseDetail: () -> Unit,
)

data class VenueDiscoveryUiState(
    val mapStyles: MapStylesConfig = DefaultVenueRepository.DEFAULT_MAP_STYLES,
    val viewMode: DiscoveryViewMode = DiscoveryViewMode.MAP,
    val searchMode: DiscoverySearchMode = DiscoverySearchMode.BOUNDS,
    val selectedGameSlugs: List<String> = emptyList(),
    val verifiedOnly: Boolean = false,
    val workingOnly: Boolean = false,
    val minCabinets: Int = 0,
    val statusFilter: VenueStatusFilter = VenueStatusFilter.OPEN_AND_TEMP_CLOSED,
    val keywordQuery: String = "",
    val radiusKm: Double = 15.0,
    val userLocation: UserLocationFix? = null,
    val isLocating: Boolean = false,
    val locationNotice: String? = null,
    val liveViewport: MapViewportSnapshot? = null,
    val searchedViewport: MapViewportSnapshot? = null,
    val areaDirty: Boolean = false,
    val rawVenues: List<VenueSummary> = emptyList(),
    val qualifyingVenues: List<VenueSummary> = emptyList(),
    val clusterOutput: ClusterOutput =
        CabinetClusterEngine.clusterVenues(ClusterInput(venues = emptyList(), zoom = DEFAULT_ZOOM)),
    val totalInBounds: Int? = null,
    val truncated: Boolean = false,
    val isLoading: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val isUnconfigured: Boolean = false,
    val isOfflineFallback: Boolean = false,
    val isStaleData: Boolean = false,
    val statusNotice: String? = null,
    val error: AppError? = null,
    val selectedVenueId: String? = null,
    val selectedClusterId: String? = null,
    val detailSheetState: VenueDetailSheetState = VenueDetailSheetState.Closed,
    val cameraCommand: MapCameraCommand? = null,
) {
    val activeFilterOptions: ClusterFilterOptions
        get() =
            ClusterFilterOptions(
                gameSlugs = selectedGameSlugs,
                workingOnly = workingOnly,
                verifiedOnly = verifiedOnly,
                minCabinets = minCabinets,
                status = statusFilter.wireValue,
            )

    val hasActiveFilters: Boolean
        get() =
            selectedGameSlugs.isNotEmpty() ||
                verifiedOnly ||
                workingOnly ||
                minCabinets > 0 ||
                statusFilter != VenueStatusFilter.OPEN_AND_TEMP_CLOSED ||
                keywordQuery.isNotBlank()

    val selectedVenue: VenueSummary?
        get() = selectedVenueId?.let { id -> qualifyingVenues.firstOrNull { it.id == id } }

    val selectedCluster: GroupClusterMarker?
        get() =
            selectedClusterId?.let { id ->
                clusterOutput.markers.filterIsInstance<GroupClusterMarker>().firstOrNull { it.id == id }
            }

    val selectedMarkerId: String?
        get() =
            when {
                selectedVenueId != null -> "venue:$selectedVenueId"
                selectedCluster != null -> selectedCluster?.id
                else -> null
            }

    val selectedClusterMembers: List<VenueSummary>
        get() {
            val cluster = selectedCluster ?: return emptyList()
            val byId = qualifyingVenues.associateBy { it.id }
            return cluster.memberVenueIds.mapNotNull { byId[it] }
        }

    companion object {
        const val DEFAULT_ZOOM = 2.1
        val DEFAULT_WORLD_BOUNDS = ViewportBounds(minLat = -85.0, minLng = -180.0, maxLat = 85.0, maxLng = 180.0)
    }
}

/**
 * Pure coroutine-scoped state machine for cabinet-aware venue discovery.
 * Shared between [VenueDiscoveryViewModel] and JVM unit tests.
 */
class VenueDiscoveryController(
    private val repository: VenueRepository,
    private val locationProvider: OneShotLocationProvider,
    private val scope: CoroutineScope,
    initialState: VenueDiscoveryUiState = VenueDiscoveryUiState(),
    private val viewportDebounceMs: Long = 200L,
    private val onStatePersist: (VenueDiscoveryUiState) -> Unit = {},
) {
    private val _uiState = MutableStateFlow(initialState)
    val uiState: StateFlow<VenueDiscoveryUiState> = _uiState.asStateFlow()

    private var venuesJob: Job? = null
    private var debounceJob: Job? = null
    private var detailJob: Job? = null
    private var locationJob: Job? = null
    private var viewportRequestSeq: Long = 0L
    private var detailRequestSeq: Long = 0L
    private var cameraNonce: Long = 0L

    fun loadMapStyles() {
        scope.launch {
            val styles = repository.loadMapStyles()
            _uiState.update { it.copy(mapStyles = styles) }
        }
    }

    fun applyMapStyles(styles: MapStylesConfig) {
        _uiState.update { it.copy(mapStyles = styles) }
    }

    fun onViewportChanged(snapshot: MapViewportSnapshot) {
        debounceJob?.cancel()
        val runUpdate = {
            applyViewportSnapshot(snapshot)
        }
        if (viewportDebounceMs <= 0L) {
            runUpdate()
        } else {
            debounceJob =
                scope.launch {
                    delay(viewportDebounceMs)
                    runUpdate()
                }
        }
    }

    private fun applyViewportSnapshot(snapshot: MapViewportSnapshot) {
        val current = _uiState.value
        val previousSearched = current.searchedViewport

        if (previousSearched == null) {
            _uiState.update { state ->
                recomputeClustering(
                    state.copy(
                        liveViewport = snapshot,
                        searchedViewport = snapshot,
                        areaDirty = false,
                    ),
                )
            }
            fetchActiveSearch()
            return
        }

        if (!snapshot.userInitiated && current.searchMode == DiscoverySearchMode.BOUNDS) {
            _uiState.update { state ->
                recomputeClustering(
                    state.copy(
                        liveViewport = snapshot,
                        searchedViewport = snapshot,
                        areaDirty = false,
                    ),
                )
            }
            fetchActiveSearch()
            return
        }

        val shouldMarkDirty =
            snapshot.userInitiated &&
                VenueDiscoveryGeometry.hasMeaningfulBoundsShift(
                    previous = previousSearched.bounds,
                    next = snapshot.bounds,
                    previousZoom = previousSearched.zoom,
                    nextZoom = snapshot.zoom,
                )

        _uiState.update { state ->
            recomputeClustering(
                state.copy(
                    liveViewport = snapshot,
                    areaDirty = state.areaDirty || shouldMarkDirty,
                ),
            )
        }
    }

    fun searchThisArea() {
        val viewport =
            _uiState.value.liveViewport
                ?: MapViewportSnapshot(
                    bounds = VenueDiscoveryUiState.DEFAULT_WORLD_BOUNDS,
                    zoom = VenueDiscoveryUiState.DEFAULT_ZOOM,
                    userInitiated = false,
                )
        _uiState.update { state ->
            recomputeClustering(
                state.copy(
                    searchMode = DiscoverySearchMode.BOUNDS,
                    searchedViewport = viewport,
                    areaDirty = false,
                    selectedClusterId = null,
                ),
            )
        }
        fetchActiveSearch()
    }

    fun refresh() {
        if (_uiState.value.searchedViewport == null && _uiState.value.searchMode == DiscoverySearchMode.BOUNDS) {
            searchThisArea()
        } else {
            fetchActiveSearch()
        }
    }

    fun locateMeOnce() {
        locationJob?.cancel()
        locationJob =
            scope.launch {
                _uiState.update { it.copy(isLocating = true, locationNotice = null) }
                when (val fixResult = locationProvider.requestCurrentLocation()) {
                    is LocationFixResult.Success -> {
                        val fix = fixResult.fix
                        val zoom = zoomForRadius(_uiState.value.radiusKm)
                        _uiState.update { state ->
                            recomputeClustering(
                                state.copy(
                                    userLocation = fix,
                                    isLocating = false,
                                    locationNotice = null,
                                    searchMode = DiscoverySearchMode.NEARBY,
                                    areaDirty = false,
                                    selectedClusterId = null,
                                    cameraCommand = nextCameraCommand(fix.lat, fix.lng, zoom),
                                ),
                            )
                        }
                        fetchActiveSearch()
                    }
                    LocationFixResult.PermissionDenied ->
                        _uiState.update {
                            it.copy(
                                isLocating = false,
                                locationNotice =
                                    "Location permission denied. Explore the map manually or enable it in Settings.",
                            )
                        }
                    LocationFixResult.ProviderDisabled ->
                        _uiState.update {
                            it.copy(
                                isLocating = false,
                                locationNotice =
                                    "Device location is turned off. Enable GPS or pan the map manually.",
                            )
                        }
                    is LocationFixResult.Unavailable ->
                        _uiState.update {
                            it.copy(
                                isLocating = false,
                                locationNotice = fixResult.message,
                            )
                        }
                }
            }
    }

    fun onLocationPermissionDenied() {
        _uiState.update {
            it.copy(
                isLocating = false,
                locationNotice =
                    "Location permission denied. You can continue exploring the map manually.",
            )
        }
    }

    fun returnToUserLocation() {
        val loc = _uiState.value.userLocation
        if (loc == null) {
            locateMeOnce()
            return
        }
        val zoom = zoomForRadius(_uiState.value.radiusKm)
        _uiState.update { state ->
            recomputeClustering(
                state.copy(
                    searchMode = DiscoverySearchMode.NEARBY,
                    areaDirty = false,
                    cameraCommand = nextCameraCommand(loc.lat, loc.lng, zoom),
                ),
            )
        }
        fetchActiveSearch()
    }

    fun updateNearbyRadius(radiusKm: Double) {
        val clamped = radiusKm.coerceIn(1.0, 250.0)
        _uiState.update { it.copy(radiusKm = clamped) }
        if (_uiState.value.searchMode == DiscoverySearchMode.NEARBY && _uiState.value.userLocation != null) {
            fetchActiveSearch()
        }
    }

    fun setViewMode(mode: DiscoveryViewMode) {
        _uiState.update { it.copy(viewMode = mode) }
        onStatePersist(_uiState.value)
    }

    fun toggleGameFilter(slug: String) {
        val clean = slug.trim().lowercase()
        _uiState.update { state ->
            val next =
                if (state.selectedGameSlugs.contains(clean)) {
                    state.selectedGameSlugs - clean
                } else {
                    state.selectedGameSlugs + clean
                }
            recomputeClustering(state.copy(selectedGameSlugs = next))
        }
        onStatePersist(_uiState.value)
        fetchActiveSearch()
    }

    fun toggleVerifiedOnly() {
        _uiState.update { state -> recomputeClustering(state.copy(verifiedOnly = !state.verifiedOnly)) }
        onStatePersist(_uiState.value)
        fetchActiveSearch()
    }

    fun toggleWorkingOnly() {
        _uiState.update { state -> recomputeClustering(state.copy(workingOnly = !state.workingOnly)) }
        onStatePersist(_uiState.value)
        fetchActiveSearch()
    }

    fun updateMinCabinets(minCabinets: Int) {
        _uiState.update { state ->
            recomputeClustering(state.copy(minCabinets = minCabinets.coerceIn(0, 10_000)))
        }
        onStatePersist(_uiState.value)
        fetchActiveSearch()
    }

    fun updateStatusFilter(status: VenueStatusFilter) {
        _uiState.update { state -> recomputeClustering(state.copy(statusFilter = status)) }
        onStatePersist(_uiState.value)
        fetchActiveSearch()
    }

    fun updateKeywordQuery(query: String) {
        _uiState.update { it.copy(keywordQuery = query.take(100)) }
        onStatePersist(_uiState.value)
        fetchActiveSearch()
    }

    fun clearAllFilters() {
        _uiState.update { state ->
            recomputeClustering(
                state.copy(
                    selectedGameSlugs = emptyList(),
                    verifiedOnly = false,
                    workingOnly = false,
                    minCabinets = 0,
                    statusFilter = VenueStatusFilter.OPEN_AND_TEMP_CLOSED,
                    keywordQuery = "",
                ),
            )
        }
        onStatePersist(_uiState.value)
        fetchActiveSearch()
    }

    fun selectMarker(marker: ClusterMarker?) {
        when (marker) {
            null -> _uiState.update { it.copy(selectedVenueId = null, selectedClusterId = null) }
            is VenueClusterMarker ->
                _uiState.update {
                    it.copy(selectedVenueId = marker.venueId, selectedClusterId = null)
                }
            is GroupClusterMarker ->
                _uiState.update {
                    it.copy(selectedVenueId = null, selectedClusterId = marker.id)
                }
        }
        onStatePersist(_uiState.value)
    }

    fun selectVenue(
        venue: VenueSummary,
        focusCamera: Boolean = true,
    ) {
        _uiState.update { state ->
            val currentZoom = state.liveViewport?.zoom ?: 14.0
            val nextZoom = maxOf(currentZoom, CabinetClusterEngine.INDIVIDUAL_MIN_ZOOM)
            state.copy(
                selectedVenueId = venue.id,
                selectedClusterId = null,
                viewMode = if (focusCamera) DiscoveryViewMode.MAP else state.viewMode,
                cameraCommand =
                    if (focusCamera) {
                        nextCameraCommand(venue.lat, venue.lng, nextZoom)
                    } else {
                        state.cameraCommand
                    },
            )
        }
        onStatePersist(_uiState.value)
    }

    fun zoomIntoCluster(cluster: GroupClusterMarker) {
        val currentZoom = _uiState.value.liveViewport?.zoom ?: 8.0
        val plan = VenueDiscoveryGeometry.computeClusterZoomPlan(cluster, currentZoom)
        _uiState.update { state ->
            state.copy(
                selectedClusterId = null,
                cameraCommand = nextCameraCommand(plan.lat, plan.lng, plan.zoom, plan.bounds),
            )
        }
    }

    fun dismissPreview() {
        _uiState.update { it.copy(selectedVenueId = null, selectedClusterId = null) }
        onStatePersist(_uiState.value)
    }

    fun openVenueDetail(
        slug: String,
        forceRefresh: Boolean = false,
    ) {
        detailJob?.cancel()
        val requestId = ++detailRequestSeq
        _uiState.update { it.copy(detailSheetState = VenueDetailSheetState.Loading(slug)) }
        detailJob =
            scope.launch {
                val result = repository.loadVenueDetail(slug, forceRefresh = forceRefresh)
                if (requestId != detailRequestSeq) return@launch
                val nextDetailState =
                    when (result) {
                        is VenueDetailLoadResult.Live ->
                            VenueDetailSheetState.Loaded(detail = result.detail, isStale = false)
                        is VenueDetailLoadResult.Cached ->
                            VenueDetailSheetState.Loaded(
                                detail = result.detail,
                                isStale = result.isStale,
                                notice = result.notice,
                            )
                        is VenueDetailLoadResult.Failure ->
                            VenueDetailSheetState.Error(slug = slug, error = result.error)
                    }
                _uiState.update { it.copy(detailSheetState = nextDetailState) }
            }
    }

    fun closeVenueDetail() {
        detailJob?.cancel()
        _uiState.update { it.copy(detailSheetState = VenueDetailSheetState.Closed) }
    }

    private fun fetchActiveSearch() {
        val state = _uiState.value
        val nearbyOrigin = state.userLocation
        val isNearby = state.searchMode == DiscoverySearchMode.NEARBY && nearbyOrigin != null
        val viewport = state.searchedViewport
        if (!isNearby && viewport == null) return

        venuesJob?.cancel()
        val requestId = ++viewportRequestSeq
        _uiState.update { it.copy(isLoading = true, error = null) }

        venuesJob =
            scope.launch {
                val result =
                    if (isNearby && nearbyOrigin != null) {
                        repository.loadNearbyVenues(
                            VenueNearbyQuery(
                                lat = nearbyOrigin.lat,
                                lng = nearbyOrigin.lng,
                                radiusKm = state.radiusKm,
                                gameSlugs = state.selectedGameSlugs,
                                verifiedOnly = state.verifiedOnly,
                                workingOnly = state.workingOnly,
                                minCabinets = state.minCabinets,
                                status = state.statusFilter,
                                query = state.keywordQuery.takeIf { it.isNotBlank() },
                            ),
                        )
                    } else {
                        repository.loadVenuesInBounds(
                            VenueBoundsQuery(
                                bounds = viewport!!.bounds,
                                gameSlugs = state.selectedGameSlugs,
                                verifiedOnly = state.verifiedOnly,
                                workingOnly = state.workingOnly,
                                minCabinets = state.minCabinets,
                                status = state.statusFilter,
                                query = state.keywordQuery.takeIf { it.isNotBlank() },
                            ),
                        )
                    }

                // Monotonic sequence guard: never allow out-of-order completion to overwrite newer state
                if (requestId != viewportRequestSeq) return@launch
                applyVenueLoadResult(result)
            }
    }

    private fun applyVenueLoadResult(result: VenueListLoadResult) {
        when (result) {
            is VenueListLoadResult.Live -> applyLiveVenues(result)
            VenueListLoadResult.Unconfigured -> applyUnconfiguredVenues()
            is VenueListLoadResult.CachedFallback -> applyCachedFallbackVenues(result)
            is VenueListLoadResult.Failure -> applyVenueFailure(result)
        }
    }

    private fun applyLiveVenues(result: VenueListLoadResult.Live) {
        _uiState.update { state ->
            recomputeClustering(
                state.copy(
                    rawVenues = result.venues,
                    totalInBounds = result.totalInBounds,
                    truncated = result.truncated,
                    isLoading = false,
                    hasLoadedOnce = true,
                    isUnconfigured = false,
                    isOfflineFallback = false,
                    isStaleData = false,
                    statusNotice = null,
                    error = null,
                ),
            )
        }
    }

    private fun applyUnconfiguredVenues() {
        _uiState.update { state ->
            recomputeClustering(
                state.copy(
                    rawVenues = emptyList(),
                    totalInBounds = null,
                    truncated = false,
                    isLoading = false,
                    hasLoadedOnce = true,
                    isUnconfigured = true,
                    isOfflineFallback = false,
                    isStaleData = false,
                    statusNotice = null,
                    error = null,
                ),
            )
        }
    }

    private fun applyCachedFallbackVenues(result: VenueListLoadResult.CachedFallback) {
        _uiState.update { state ->
            recomputeClustering(
                state.copy(
                    rawVenues = result.venues,
                    totalInBounds = null,
                    truncated = false,
                    isLoading = false,
                    hasLoadedOnce = true,
                    isUnconfigured = false,
                    isOfflineFallback = true,
                    isStaleData = result.isStale,
                    statusNotice = result.notice,
                    error = result.error,
                ),
            )
        }
    }

    private fun applyVenueFailure(result: VenueListLoadResult.Failure) {
        _uiState.update { state ->
            val preserveStale = state.rawVenues.isNotEmpty()
            state.copy(
                isLoading = false,
                isStaleData = preserveStale || state.isStaleData,
                statusNotice =
                    if (preserveStale) {
                        "Showing previous results (stale). Refresh failed."
                    } else {
                        state.statusNotice
                    },
                error = result.error,
            )
        }
    }

    private fun recomputeClustering(state: VenueDiscoveryUiState): VenueDiscoveryUiState {
        val filter = state.activeFilterOptions
        val userLoc = state.userLocation
        val qualifying =
            state.rawVenues
                .filter { CabinetClusterEngine.computeEffectiveCabinetCount(it, filter).included }
                .map { venue ->
                    val existingDist = venue.distanceKm
                    if (userLoc == null) {
                        venue.copy(distanceKm = null)
                    } else if (existingDist != null && existingDist.isFinite()) {
                        venue
                    } else {
                        venue.copy(
                            distanceKm =
                                VenueDiscoveryGeometry.haversineDistanceKm(
                                    userLoc.lat,
                                    userLoc.lng,
                                    venue.lat,
                                    venue.lng,
                                ),
                        )
                    }
                }.let { list ->
                    if (userLoc != null) {
                        list.sortedWith(
                            compareBy<VenueSummary> { it.distanceKm ?: Double.POSITIVE_INFINITY }
                                .thenBy { it.name },
                        )
                    } else {
                        list
                    }
                }

        val zoom = CabinetClusterEngine.quantizeZoom(state.liveViewport?.zoom ?: VenueDiscoveryUiState.DEFAULT_ZOOM)
        val output =
            CabinetClusterEngine.clusterVenues(
                ClusterInput(
                    venues = qualifying,
                    zoom = zoom,
                    filter = filter,
                    totalInBounds = state.totalInBounds,
                    truncated = state.truncated,
                ),
            )
        return state.copy(qualifyingVenues = qualifying, clusterOutput = output)
    }

    private fun nextCameraCommand(
        lat: Double,
        lng: Double,
        zoom: Double,
        bounds: ClusterBounds? = null,
    ): MapCameraCommand {
        cameraNonce += 1L
        return MapCameraCommand(lat = lat, lng = lng, zoom = zoom, bounds = bounds, nonce = cameraNonce)
    }

    private fun zoomForRadius(radiusKm: Double): Double =
        when {
            radiusKm <= 5.0 -> 13.0
            radiusKm <= 15.0 -> 11.5
            radiusKm <= 50.0 -> 10.0
            else -> 8.5
        }
}

@HiltViewModel
class VenueDiscoveryViewModel
    @Inject
    constructor(
        repository: DefaultVenueRepository,
        locationProvider: AndroidOneShotLocationProvider,
        private val savedStateHandle: SavedStateHandle,
    ) : ViewModel() {
        val controller: VenueDiscoveryController =
            VenueDiscoveryController(
                repository = repository,
                locationProvider = locationProvider,
                scope = viewModelScope,
                initialState = restoreSavedState(savedStateHandle),
                onStatePersist = { state -> persistState(savedStateHandle, state) },
            )

        val uiState: StateFlow<VenueDiscoveryUiState> = controller.uiState

        private companion object {
            const val KEY_GAMES = "venue_games"
            const val KEY_VERIFIED = "venue_verified"
            const val KEY_WORKING = "venue_working"
            const val KEY_MIN_CABS = "venue_min_cabs"
            const val KEY_STATUS = "venue_status"
            const val KEY_VIEW_MODE = "venue_view_mode"
            const val KEY_SELECTED_VENUE = "venue_selected_id"

            fun restoreSavedState(handle: SavedStateHandle): VenueDiscoveryUiState {
                val games = handle.get<ArrayList<String>>(KEY_GAMES)?.toList().orEmpty()
                val statusName = handle.get<String>(KEY_STATUS)
                val status =
                    VenueStatusFilter.entries.firstOrNull { it.name == statusName }
                        ?: VenueStatusFilter.OPEN_AND_TEMP_CLOSED
                val viewModeName = handle.get<String>(KEY_VIEW_MODE)
                val viewMode =
                    DiscoveryViewMode.entries.firstOrNull { it.name == viewModeName }
                        ?: DiscoveryViewMode.MAP
                return VenueDiscoveryUiState(
                    selectedGameSlugs = games,
                    verifiedOnly = handle.get<Boolean>(KEY_VERIFIED) ?: false,
                    workingOnly = handle.get<Boolean>(KEY_WORKING) ?: false,
                    minCabinets = handle.get<Int>(KEY_MIN_CABS) ?: 0,
                    statusFilter = status,
                    viewMode = viewMode,
                    selectedVenueId = handle.get<String>(KEY_SELECTED_VENUE),
                )
            }

            fun persistState(
                handle: SavedStateHandle,
                state: VenueDiscoveryUiState,
            ) {
                handle[KEY_GAMES] = ArrayList(state.selectedGameSlugs)
                handle[KEY_VERIFIED] = state.verifiedOnly
                handle[KEY_WORKING] = state.workingOnly
                handle[KEY_MIN_CABS] = state.minCabinets
                handle[KEY_STATUS] = state.statusFilter.name
                handle[KEY_VIEW_MODE] = state.viewMode.name
                handle[KEY_SELECTED_VENUE] = state.selectedVenueId
            }
        }
    }
