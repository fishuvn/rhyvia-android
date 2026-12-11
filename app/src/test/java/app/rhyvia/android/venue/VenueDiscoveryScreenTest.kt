package app.rhyvia.android.venue

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import app.rhyvia.android.core.designsystem.theme.RhyviaTheme
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CabinetClusterEngine
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ClusterInput
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.GroupClusterMarker
import app.rhyvia.android.core.model.InventoryStatus
import app.rhyvia.android.core.model.VenueGameAggregate
import app.rhyvia.android.core.model.VenueStatus
import app.rhyvia.android.core.model.VenueSummary
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.pow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class VenueDiscoveryScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val games =
        listOf(
            Game("g1", "maimai-dx", "maimai DX", "maimai", "SEGA", sortOrder = 1),
            Game("g2", "chunithm", "CHUNITHM", "CHUNI", "SEGA", sortOrder = 2),
        )

    private val sampleVenues =
        listOf(
            VenueSummary(
                id = "v1",
                slug = "aeon-3f",
                name = "AEON Arcade 3F",
                address = "1-1 Mall Rd",
                city = "Tokyo",
                countryCode = "JP",
                lat = 10.8012,
                lng = 106.6174,
                status = VenueStatus.ACTIVE,
                isVerified = true,
                verifiedAt = "2026-10-15T09:30:00Z",
                lastInventoryConfirmedAt = "2026-11-28T14:20:00Z",
                totalCabinetCount = 6,
                inventoryStatus = InventoryStatus.CONFIRMED,
                games = listOf(VenueGameAggregate("maimai-dx", "maimai DX", "maimai", null, 6, 6)),
            ),
            VenueSummary(
                id = "v2",
                slug = "aeon-4f",
                name = "AEON Arcade 4F",
                address = "1-1 Mall Rd",
                city = "Tokyo",
                countryCode = "JP",
                lat = 10.80125,
                lng = 106.61744,
                status = VenueStatus.ACTIVE,
                isVerified = false,
                totalCabinetCount = 0,
                inventoryStatus = InventoryStatus.UNKNOWN,
            ),
        )

    @Suppress("LongParameterList")
    private fun noopCallbacks(
        onToggleGame: (String) -> Unit = {},
        onSetViewMode: (DiscoveryViewMode) -> Unit = {},
        onSelectVenue: (VenueSummary) -> Unit = {},
        onSearchThisArea: () -> Unit = {},
        onRefresh: () -> Unit = {},
        onClearFilters: () -> Unit = {},
    ): VenueDiscoveryCallbacks =
        VenueDiscoveryCallbacks(
            onViewportChanged = {},
            onSearchThisArea = onSearchThisArea,
            onRefresh = onRefresh,
            onLocateMe = {},
            onLocationPermissionDenied = {},
            onReturnToUserLocation = {},
            onSetViewMode = onSetViewMode,
            onToggleGame = onToggleGame,
            onToggleVerifiedOnly = {},
            onToggleWorkingOnly = {},
            onUpdateMinCabinets = {},
            onUpdateStatusFilter = {},
            onClearFilters = onClearFilters,
            onSelectMarker = {},
            onSelectVenue = onSelectVenue,
            onZoomIntoCluster = {},
            onDismissPreview = {},
            onOpenDetail = {},
            onRetryDetail = {},
            onCloseDetail = {},
        )

    private fun buildTruncatedClusterState(): VenueDiscoveryUiState {
        val output =
            CabinetClusterEngine.clusterVenues(
                ClusterInput(venues = sampleVenues, zoom = 15.0, totalInBounds = 620, truncated = true),
            )
        val cluster = output.markers.single() as GroupClusterMarker
        return VenueDiscoveryUiState(
            rawVenues = sampleVenues,
            qualifyingVenues = sampleVenues,
            clusterOutput = output,
            totalInBounds = 620,
            truncated = true,
            areaDirty = true,
            isStaleData = true,
            error =
                AppError(
                    code = CanonicalErrorCode.RATE_LIMITED,
                    message = "Rate limit exceeded",
                    retryable = true,
                    retryAfterSeconds = 15,
                ),
            selectedClusterId = cluster.id,
        )
    }

    @Test
    fun `renders colocated cluster preview, switches to unknown venue preview, and displays banners`() {
        var toggledGame: String? = null
        var searchAreaTapped = false
        var uiState by mutableStateOf(buildTruncatedClusterState())

        composeRule.setContent {
            RhyviaTheme {
                VenueDiscoveryScreen(
                    state = uiState,
                    games = games,
                    callbacks =
                        noopCallbacks(
                            onToggleGame = {
                                toggledGame = it
                                uiState = uiState.copy(selectedGameSlugs = listOf(it))
                            },
                            onSetViewMode = { uiState = uiState.copy(viewMode = it) },
                            onSelectVenue = { venue ->
                                uiState = uiState.copy(selectedVenueId = venue.id, selectedClusterId = null)
                            },
                            onSearchThisArea = { searchAreaTapped = true },
                        ),
                    mapContent = { mod -> Box(mod) { Text("MapCanvasStub") } },
                )
            }
        }

        composeRule.onNodeWithText("6 cabs · 2 venues · 1 unknown").assertIsDisplayed()
        composeRule.onNodeWithText("Search this area", substring = true).performClick()
        assertThat(searchAreaTapped).isTrue()
        composeRule.onNodeWithText("Rate limit reached (429). Retry in 15s.").assertIsDisplayed()

        composeRule.onNodeWithText("6 cabinets").assertIsDisplayed()
        composeRule.onNodeWithText("2 venues · 1 unconfirmed").assertIsDisplayed()
        composeRule.onNodeWithText("Co-located venues").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Filter arcades").performClick()
        composeRule.onNodeWithText("Minimum cabinets").assertIsDisplayed()
        val firstGame = composeRule.onNodeWithText("maimai DX")
        firstGame.performScrollTo().assertIsDisplayed().assertIsOff()
        firstGame.performSemanticsAction(SemanticsActions.OnClick)
        firstGame.assertIsOn()
        assertThat(toggledGame).isEqualTo("maimai-dx")
        composeRule.onNodeWithText("Done").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.onNodeWithText("Map filters").assertDoesNotExist()
        composeRule.onNodeWithContentDescription("Edit active filters").assertIsDisplayed()

        composeRule.onNodeWithText("AEON Arcade 4F").performClick()
        composeRule.onNodeWithContentDescription("Inventory unconfirmed").assertIsDisplayed()
        composeRule.onNodeWithText("Moderator verified").assertIsDisplayed()
        composeRule.onNodeWithText("Inventory confirmed").assertIsDisplayed()

        composeRule.onNodeWithContentDescription("Show venue list").performClick()
        composeRule.onNodeWithText("AEON Arcade 3F").assertIsDisplayed()
        composeRule.onNodeWithText("AEON Arcade 4F").assertIsDisplayed()
    }

    @Test
    fun `renders distinct loading, empty-area, and request-failure states with working actions`() {
        var retried = false
        var searchedArea = false
        var clearedFilters = false
        var uiState by mutableStateOf(VenueDiscoveryUiState(isLoading = true, hasLoadedOnce = false))

        composeRule.setContent {
            RhyviaTheme {
                VenueDiscoveryScreen(
                    state = uiState,
                    games = games,
                    callbacks =
                        noopCallbacks(
                            onSearchThisArea = { searchedArea = true },
                            onRefresh = { retried = true },
                            onClearFilters = { clearedFilters = true },
                        ),
                    mapContent = { mod -> Box(mod) { Text("MapCanvasStub") } },
                )
            }
        }

        composeRule.onNodeWithText("Fetching arcades and cabinet counts for the current map view.").assertIsDisplayed()

        uiState = VenueDiscoveryUiState(isLoading = false, hasLoadedOnce = true)
        composeRule.onNodeWithText("No venues in this area").assertIsDisplayed()
        composeRule.onNodeWithText("Search this area").performClick()
        assertThat(searchedArea).isTrue()

        uiState = VenueDiscoveryUiState(isLoading = false, hasLoadedOnce = true, verifiedOnly = true)
        composeRule.onNodeWithText("No matching venues in this area").assertIsDisplayed()
        composeRule.onNodeWithText("Active filters are hiding venues here", substring = true).assertIsDisplayed()
        composeRule.onAllNodesWithText("Clear filters").onLast().performClick()
        assertThat(clearedFilters).isTrue()

        uiState =
            VenueDiscoveryUiState(
                isLoading = false,
                hasLoadedOnce = false,
                error = AppError(CanonicalErrorCode.UNAVAILABLE, "Staging server timed out"),
            )
        composeRule.onNodeWithText("Couldn't load venues").assertIsDisplayed()
        composeRule.onNodeWithText("Staging server timed out").assertIsDisplayed()
        composeRule.onNodeWithText("Retry").performClick()
        assertThat(retried).isTrue()
    }

    private fun hanoiStagingVenues(): List<VenueSummary> =
        listOf(
            VenueSummary(
                id = "47958d6e-a002-419a-96ff-b2ba33fe7106",
                slug = "dream-games-long-bi-n",
                name = "Dream Games Long Biên",
                address = "27 Đ. Cổ Linh, Long Biên, Hà Nội, Vietnam",
                city = "Hà Nội",
                countryCode = "VN",
                lat = 21.0267875,
                lng = 105.9004656,
                status = VenueStatus.ACTIVE,
                isVerified = true,
                totalCabinetCount = 3,
                inventoryStatus = InventoryStatus.CONFIRMED,
                games =
                    listOf(
                        VenueGameAggregate("maimai-dx", "maimai DX", "maimai", "#0EA5E9", 2, 2),
                        VenueGameAggregate("chunithm", "CHUNITHM", "CHUNI", "#F59E0B", 1, 1),
                    ),
            ),
            VenueSummary(
                id = "16dcc134-4571-49f6-90ef-e007d0f9b09d",
                slug = "timezone-long-bien",
                name = "Timezone Long Bien",
                address = "AEON Mall Long Biên, Hanoi, Hà Nội, Vietnam",
                city = "Hanoi",
                countryCode = "VN",
                lat = 21.0271231,
                lng = 105.8999586,
                status = VenueStatus.ACTIVE,
                isVerified = true,
                totalCabinetCount = 1,
                inventoryStatus = InventoryStatus.CONFIRMED,
                games = listOf(VenueGameAggregate("maimai-dx", "maimai DX", "maimai", "#0EA5E9", 1, 1)),
            ),
        )

    @Test
    fun `local map badges handle counts unknown and overflow and leave base map images alone`() {
        listOf("0", "4", "99", "125", "999+", "?").forEach { label ->
            val image = checkNotNull(CabinetBadgeImage.draw("rhyvia-cabinet:#0E1117:$label"))
            assertThat(image.width).isGreaterThan(0)
            assertThat(image.height).isGreaterThan(0)
        }
        assertThat(CabinetBadgeImage.draw("other:#FFFFFF:1")).isNull()
        assertThat(CabinetBadgeImage.draw("rhyvia-cabinet:invalid:1")).isNull()
        assertThat(CabinetBadgeImage.draw("rhyvia-cabinet:#FFFFFF:10000")).isNull()
    }

    @Test
    fun `initial map covers both Long Bien venues at compact width without a location fix`() {
        val halfWidth = 160.0 * 360 / (512.0 * 2.0.pow(INITIAL_MAP_ZOOM))
        assertThat(INITIAL_MAP_ZOOM).isAtLeast(10.0)
        hanoiStagingVenues().forEach { venue ->
            assertThat(abs(venue.lng - INITIAL_MAP_LNG)).isLessThan(halfWidth)
            assertThat(abs(venue.lat - INITIAL_MAP_LAT)).isLessThan(0.01)
        }
    }

    @Test
    fun `renders Hanoi staging viewport totals of 2 venues and 4 cabinets`() {
        val hanoiVenues = hanoiStagingVenues()
        val output =
            CabinetClusterEngine.clusterVenues(
                ClusterInput(venues = hanoiVenues, zoom = 12.0, totalInBounds = 2, truncated = false),
            )
        val uiState =
            VenueDiscoveryUiState(
                rawVenues = hanoiVenues,
                qualifyingVenues = hanoiVenues,
                clusterOutput = output,
                totalInBounds = 2,
                hasLoadedOnce = true,
            )

        composeRule.setContent {
            RhyviaTheme {
                VenueDiscoveryScreen(
                    state = uiState,
                    games = games,
                    callbacks = noopCallbacks(),
                    mapContent = { mod -> Box(mod) { Text("MapCanvasStub") } },
                )
            }
        }

        composeRule.onNodeWithText("4 cabs · 2 venues").assertIsDisplayed()
    }
}
