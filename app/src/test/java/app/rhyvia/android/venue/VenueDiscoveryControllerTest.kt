package app.rhyvia.android.venue

import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CabinetCondition
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.GroupClusterMarker
import app.rhyvia.android.core.model.InventoryStatus
import app.rhyvia.android.core.model.MapStylesConfig
import app.rhyvia.android.core.model.PaymentType
import app.rhyvia.android.core.model.PublicVenueCabinet
import app.rhyvia.android.core.model.PublicVenueDetail
import app.rhyvia.android.core.model.PublicVenueDetailResponse
import app.rhyvia.android.core.model.VenueBoundsQuery
import app.rhyvia.android.core.model.VenueGameAggregate
import app.rhyvia.android.core.model.VenueNearbyQuery
import app.rhyvia.android.core.model.VenueStatus
import app.rhyvia.android.core.model.VenueStatusFilter
import app.rhyvia.android.core.model.VenueSummary
import app.rhyvia.android.core.model.ViewportBounds
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

private class FakeVenueRepository : VenueRepository {
    var boundsHandler: suspend (VenueBoundsQuery) -> VenueListLoadResult = {
        VenueListLoadResult.Live(emptyList(), 0, false, 1_000L, 30)
    }
    var nearbyHandler: suspend (VenueNearbyQuery) -> VenueListLoadResult = {
        VenueListLoadResult.Live(emptyList(), null, false, 1_000L, 30)
    }
    var detailHandler: suspend (String, Boolean) -> VenueDetailLoadResult = { _, _ ->
        VenueDetailLoadResult.Failure(AppError(CanonicalErrorCode.NOT_FOUND, "Not found"))
    }
    val boundsQueries = mutableListOf<VenueBoundsQuery>()
    val nearbyQueries = mutableListOf<VenueNearbyQuery>()

    override suspend fun loadMapStyles(): MapStylesConfig = DefaultVenueRepository.DEFAULT_MAP_STYLES

    override suspend fun loadVenuesInBounds(query: VenueBoundsQuery): VenueListLoadResult {
        boundsQueries.add(query)
        return boundsHandler(query)
    }

    override suspend fun loadNearbyVenues(query: VenueNearbyQuery): VenueListLoadResult {
        nearbyQueries.add(query)
        return nearbyHandler(query)
    }

    override suspend fun loadVenueDetail(
        slug: String,
        forceRefresh: Boolean,
    ): VenueDetailLoadResult = detailHandler(slug, forceRefresh)
}

private class FakeOneShotLocationProvider(
    var result: LocationFixResult = LocationFixResult.Success(UserLocationFix(35.661, 139.699, 20)),
) : OneShotLocationProvider {
    var requestCount: Int = 0

    override fun hasLocationPermission(): Boolean = result !is LocationFixResult.PermissionDenied

    override suspend fun requestCurrentLocation(): LocationFixResult {
        requestCount += 1
        return result
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class VenueDiscoveryControllerTest {
    private val tokyoVenues =
        listOf(
            VenueSummary(
                id = "00000000-0000-4000-8000-000000000001",
                slug = "round1-shibuya",
                name = "Round1 Shibuya",
                address = "1-12-10 Udagawacho",
                city = "Tokyo",
                countryCode = "JP",
                lat = 35.6619,
                lng = 139.6987,
                status = VenueStatus.ACTIVE,
                isVerified = true,
                verifiedAt = "2026-10-15T09:30:00Z",
                lastInventoryConfirmedAt = "2026-11-28T14:20:00Z",
                totalCabinetCount = 12,
                inventoryStatus = InventoryStatus.CONFIRMED,
                games =
                    listOf(
                        VenueGameAggregate("maimai-dx", "maimai DX", "maimai", "#2563eb", 4, 4),
                        VenueGameAggregate("chunithm", "CHUNITHM", "CHUNI", "#eab308", 4, 4),
                        VenueGameAggregate("sound-voltex", "SOUND VOLTEX", "SDVX", "#ec4899", 4, 4),
                    ),
            ),
            VenueSummary(
                id = "00000000-0000-4000-8000-000000000002",
                slug = "gigo-shibuya",
                name = "GiGO Shibuya",
                address = "2-24-12 Dogenzaka",
                city = "Tokyo",
                countryCode = "JP",
                lat = 35.6594,
                lng = 139.7016,
                status = VenueStatus.ACTIVE,
                isVerified = true,
                totalCabinetCount = 8,
                inventoryStatus = InventoryStatus.CONFIRMED,
                openReportsCount = 1,
                games =
                    listOf(
                        VenueGameAggregate("maimai-dx", "maimai DX", "maimai", "#2563eb", 3, 2),
                        VenueGameAggregate("chunithm", "CHUNITHM", "CHUNI", "#eab308", 5, 5),
                    ),
            ),
            VenueSummary(
                id = "00000000-0000-4000-8000-000000000003",
                slug = "hey-akihabara",
                name = "Taito HEY Akihabara",
                address = "1-10-5 Sotokanda",
                city = "Tokyo",
                countryCode = "JP",
                lat = 35.6997,
                lng = 139.7709,
                status = VenueStatus.ACTIVE,
                isVerified = true,
                totalCabinetCount = 15,
                inventoryStatus = InventoryStatus.CONFIRMED,
                games =
                    listOf(
                        VenueGameAggregate("maimai-dx", "maimai DX", "maimai", "#2563eb", 5, 5),
                        VenueGameAggregate("sound-voltex", "SOUND VOLTEX", "SDVX", "#ec4899", 10, 10),
                    ),
            ),
            VenueSummary(
                id = "00000000-0000-4000-8000-000000000004",
                slug = "gigo-akihabara-3",
                name = "GiGO Akihabara 3",
                address = "1-11-11 Sotokanda",
                city = "Tokyo",
                countryCode = "JP",
                lat = 35.6986,
                lng = 139.7715,
                status = VenueStatus.ACTIVE,
                isVerified = true,
                totalCabinetCount = 13,
                inventoryStatus = InventoryStatus.CONFIRMED,
                games =
                    listOf(
                        VenueGameAggregate("chunithm", "CHUNITHM", "CHUNI", "#eab308", 13, 13),
                    ),
            ),
        )

    @Test
    fun `clusters venues with cabinet sums, updates totals on filters, and supports Search This Area`() =
        runTest {
            val repo = FakeVenueRepository()
            repo.boundsHandler = {
                VenueListLoadResult.Live(tokyoVenues, totalInBounds = 4, truncated = false, 1_000L, 30)
            }
            val loc = FakeOneShotLocationProvider()
            val controller = VenueDiscoveryController(repo, loc, this, viewportDebounceMs = 0L)

            val z8Bounds = ViewportBounds(35.4, 139.4, 35.9, 140.0)
            controller.onViewportChanged(MapViewportSnapshot(z8Bounds, zoom = 8.0, userInitiated = false))
            advanceUntilIdle()

            assertThat(controller.uiState.value.clusterOutput.totalCabinets).isEqualTo(48)
            assertThat(controller.uiState.value.clusterOutput.totalVenues).isEqualTo(4)
            val cluster = controller.uiState.value.clusterOutput.markers.single() as GroupClusterMarker
            assertThat(cluster.badgeLabel).isEqualTo("48")
            assertThat(cluster.venueCount).isEqualTo(4)

            // Filter maimai-dx -> 12 cabinets across 3 venues
            controller.toggleGameFilter("maimai-dx")
            advanceUntilIdle()
            assertThat(controller.uiState.value.clusterOutput.totalCabinets).isEqualTo(12)
            assertThat(controller.uiState.value.clusterOutput.totalVenues).isEqualTo(3)

            // Working-only -> 11 cabinets (GiGO has 1 cabinet under high-severity report)
            controller.toggleWorkingOnly()
            advanceUntilIdle()
            assertThat(controller.uiState.value.clusterOutput.totalCabinets).isEqualTo(11)

            // Tiny pan does NOT mark areaDirty
            val countBeforePan = repo.boundsQueries.size
            controller.onViewportChanged(
                MapViewportSnapshot(ViewportBounds(35.405, 139.405, 35.905, 140.005), zoom = 8.1, userInitiated = true),
            )
            assertThat(controller.uiState.value.areaDirty).isFalse()
            assertThat(repo.boundsQueries.size).isEqualTo(countBeforePan)

            // Meaningful pan marks areaDirty without auto-fetching until Search This Area is tapped
            controller.onViewportChanged(
                MapViewportSnapshot(ViewportBounds(34.4, 135.2, 34.9, 135.8), zoom = 8.0, userInitiated = true),
            )
            assertThat(controller.uiState.value.areaDirty).isTrue()
            assertThat(repo.boundsQueries.size).isEqualTo(countBeforePan)

            controller.searchThisArea()
            advanceUntilIdle()
            assertThat(controller.uiState.value.areaDirty).isFalse()
            assertThat(repo.boundsQueries.size).isEqualTo(countBeforePan + 1)
        }

    @Test
    fun `cancels obsolete viewport requests and prevents out-of-order responses overwriting newer state`() =
        runTest {
            val firstResponse = CompletableDeferred<VenueListLoadResult>()
            val secondResponse = CompletableDeferred<VenueListLoadResult>()
            var callCount = 0

            val repo = FakeVenueRepository()
            repo.boundsHandler = {
                callCount += 1
                if (callCount == 1) firstResponse.await() else secondResponse.await()
            }
            val controller =
                VenueDiscoveryController(repo, FakeOneShotLocationProvider(), this, viewportDebounceMs = 0L)

            controller.onViewportChanged(
                MapViewportSnapshot(ViewportBounds(35.0, 139.0, 36.0, 140.0), zoom = 14.0, userInitiated = false),
            )
            runCurrent()
            assertThat(callCount).isEqualTo(1)

            // Trigger newer filter query while first is in flight -> cancels first and advances sequence
            controller.toggleVerifiedOnly()
            runCurrent()
            assertThat(callCount).isEqualTo(2)

            // Complete second (newer) response first
            secondResponse.complete(
                VenueListLoadResult.Live(listOf(tokyoVenues[0]), totalInBounds = 1, truncated = false, 2_000L, 30),
            )
            advanceUntilIdle()
            assertThat(controller.uiState.value.rawVenues.map { it.slug }).containsExactly("round1-shibuya")

            // Late completion of first (stale) response MUST NOT overwrite newer state
            firstResponse.complete(
                VenueListLoadResult.Live(tokyoVenues, totalInBounds = 4, truncated = false, 1_000L, 30),
            )
            advanceUntilIdle()
            assertThat(controller.uiState.value.rawVenues.map { it.slug }).containsExactly("round1-shibuya")
        }

    private fun sampleDetailResponse(slug: String): PublicVenueDetailResponse =
        PublicVenueDetailResponse(
            venue =
                PublicVenueDetail(
                    id = tokyoVenues[0].id,
                    slug = slug,
                    name = "Round1 Shibuya",
                    address = "1-12-10 Udagawacho",
                    city = "Tokyo",
                    countryCode = "JP",
                    lat = 35.6619,
                    lng = 139.6987,
                    hoursText = "Daily 10:00-23:50",
                    status = VenueStatus.ACTIVE,
                    isVerified = true,
                    verifiedAt = "2026-10-15T09:30:00Z",
                    lastInventoryConfirmedAt = "2026-11-28T14:20:00Z",
                    totalCabinetCount = 12,
                    workingCabinetCount = 12,
                    inventoryStatus = InventoryStatus.CONFIRMED,
                    openReportsCount = 0,
                    openHighSeverityReportsCount = 0,
                    updatedAt = "2026-11-28T14:20:00Z",
                ),
            cabinets =
                listOf(
                    PublicVenueCabinet(
                        id = "c1",
                        label = "maimai #1",
                        paymentType = PaymentType.BOTH,
                        condition = CabinetCondition.WORKING,
                        isWorking = true,
                    ),
                ),
        )

    @Test
    fun `handles Locate Me, venue detail loading, and permission denial`() =
        runTest {
            val repo = FakeVenueRepository()
            repo.nearbyHandler = {
                VenueListLoadResult.Live(listOf(tokyoVenues[0]), totalInBounds = null, truncated = false, 1_000L, 30)
            }
            repo.detailHandler = { slug, _ ->
                VenueDetailLoadResult.Live(detail = sampleDetailResponse(slug), fetchedAtEpochMs = 1_500L)
            }
            val loc = FakeOneShotLocationProvider()
            val controller = VenueDiscoveryController(repo, loc, this, viewportDebounceMs = 0L)

            controller.locateMeOnce()
            advanceUntilIdle()
            assertThat(loc.requestCount).isEqualTo(1)
            assertThat(controller.uiState.value.searchMode).isEqualTo(DiscoverySearchMode.NEARBY)
            assertThat(controller.uiState.value.qualifyingVenues.single().distanceKm).isNotNull()

            controller.openVenueDetail("round1-shibuya")
            advanceUntilIdle()
            val loadedDetail = controller.uiState.value.detailSheetState as VenueDetailSheetState.Loaded
            assertThat(loadedDetail.detail.venue.hoursText).isEqualTo("Daily 10:00-23:50")

            loc.result = LocationFixResult.PermissionDenied
            controller.locateMeOnce()
            advanceUntilIdle()
            assertThat(controller.uiState.value.locationNotice).contains("Location permission denied")
        }

    @Test
    fun `handles 429 stale fallback, truncated bounds, and unconfigured state`() =
        runTest {
            val repo = FakeVenueRepository()
            repo.nearbyHandler = {
                VenueListLoadResult.Live(listOf(tokyoVenues[0]), totalInBounds = null, truncated = false, 1_000L, 30)
            }
            val controller =
                VenueDiscoveryController(repo, FakeOneShotLocationProvider(), this, viewportDebounceMs = 0L)
            controller.locateMeOnce()
            advanceUntilIdle()

            repo.nearbyHandler = {
                VenueListLoadResult.Failure(
                    AppError(
                        code = CanonicalErrorCode.RATE_LIMITED,
                        message = "Rate limit exceeded",
                        retryable = true,
                        retryAfterSeconds = 18,
                    ),
                )
            }
            controller.refresh()
            advanceUntilIdle()
            assertThat(controller.uiState.value.error?.code).isEqualTo(CanonicalErrorCode.RATE_LIMITED)
            assertThat(controller.uiState.value.error?.retryAfterSeconds).isEqualTo(18)
            assertThat(controller.uiState.value.isStaleData).isTrue()
            assertThat(controller.uiState.value.rawVenues).hasSize(1)

            repo.boundsHandler = {
                VenueListLoadResult.Live(tokyoVenues, totalInBounds = 620, truncated = true, 2_000L, 30)
            }
            controller.searchThisArea()
            advanceUntilIdle()
            assertThat(controller.uiState.value.truncated).isTrue()
            assertThat(controller.uiState.value.clusterOutput.isExhaustive).isFalse()

            repo.boundsHandler = { VenueListLoadResult.Unconfigured }
            controller.updateStatusFilter(VenueStatusFilter.ALL)
            advanceUntilIdle()
            assertThat(controller.uiState.value.isUnconfigured).isTrue()
        }

    @Test
    fun `Hanoi staging viewport produces 2 venues and 4 cabinets`() =
        runTest {
            val hanoiVenues =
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
            val repo = FakeVenueRepository()
            repo.boundsHandler = {
                VenueListLoadResult.Live(hanoiVenues, totalInBounds = 2, truncated = false, 1_000L, 30)
            }
            val controller =
                VenueDiscoveryController(repo, FakeOneShotLocationProvider(), this, viewportDebounceMs = 0L)

            val hanoiBounds = ViewportBounds(minLat = 20.90, minLng = 105.70, maxLat = 21.15, maxLng = 105.95)
            controller.onViewportChanged(MapViewportSnapshot(hanoiBounds, zoom = 11.5, userInitiated = false))
            advanceUntilIdle()

            assertThat(controller.uiState.value.clusterOutput.totalVenues).isEqualTo(2)
            assertThat(controller.uiState.value.clusterOutput.totalCabinets).isEqualTo(4)
            assertThat(controller.uiState.value.qualifyingVenues).hasSize(2)
        }
}
