package app.rhyvia.android.venue

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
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

    private fun noopCallbacks(
        onToggleGame: (String) -> Unit = {},
        onSetViewMode: (DiscoveryViewMode) -> Unit = {},
        onSelectVenue: (VenueSummary) -> Unit = {},
        onSearchThisArea: () -> Unit = {},
    ): VenueDiscoveryCallbacks =
        VenueDiscoveryCallbacks(
            onViewportChanged = {},
            onSearchThisArea = onSearchThisArea,
            onRefresh = {},
            onLocateMe = {},
            onLocationPermissionDenied = {},
            onReturnToUserLocation = {},
            onSetViewMode = onSetViewMode,
            onToggleGame = onToggleGame,
            onToggleVerifiedOnly = {},
            onToggleWorkingOnly = {},
            onUpdateMinCabinets = {},
            onUpdateStatusFilter = {},
            onClearFilters = {},
            onSelectMarker = {},
            onSelectVenue = onSelectVenue,
            onZoomIntoCluster = {},
            onDismissPreview = {},
            onOpenDetail = {},
            onRetryDetail = {},
            onCloseDetail = {},
        )

    @Test
    fun `renders colocated cluster preview, switches to unknown venue preview, and displays banners`() {
        val output =
            CabinetClusterEngine.clusterVenues(
                ClusterInput(venues = sampleVenues, zoom = 15.0, totalInBounds = 620, truncated = true),
            )
        val cluster = output.markers.single() as GroupClusterMarker
        var toggledGame: String? = null
        var searchAreaTapped = false
        var uiState by mutableStateOf(
            VenueDiscoveryUiState(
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
            ),
        )

        composeRule.setContent {
            RhyviaTheme {
                VenueDiscoveryScreen(
                    state = uiState,
                    games = games,
                    callbacks =
                        noopCallbacks(
                            onToggleGame = { toggledGame = it },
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

        // Top summary + banners + Search This Area
        composeRule.onNodeWithText("6 cabs · 2 venues · 1 unknown").assertIsDisplayed()
        composeRule.onNodeWithText("Search this area", substring = true).performClick()
        assertThat(searchAreaTapped).isTrue()
        composeRule.onNodeWithText("Rate limit reached (429). Retry in 15s.").assertIsDisplayed()

        // Colocated cluster preview displays cabinet sum separated from venue count + unknown badge
        composeRule.onNodeWithText("6 cabinets").assertIsDisplayed()
        composeRule.onNodeWithText("2 venues · 1 unconfirmed").assertIsDisplayed()
        composeRule.onNodeWithText("Co-located venues").assertIsDisplayed()

        // Filter chip interaction
        composeRule.onNodeWithText("maimai").performClick()
        assertThat(toggledGame).isEqualTo("maimai-dx")

        // Pick unknown-inventory member from colocated cluster -> VenuePreviewCard shows '?' (never '0')
        composeRule.onNodeWithText("AEON Arcade 4F").performClick()
        composeRule.onNodeWithContentDescription("Inventory unconfirmed").assertIsDisplayed()
        composeRule.onNodeWithText("Moderator verified").assertIsDisplayed()
        composeRule.onNodeWithText("Inventory confirmed").assertIsDisplayed()

        // Switch to synchronized List view
        composeRule.onNodeWithText("List", substring = true).performClick()
        composeRule.onNodeWithText("AEON Arcade 3F").assertIsDisplayed()
        composeRule.onNodeWithText("AEON Arcade 4F").assertIsDisplayed()
    }
}
