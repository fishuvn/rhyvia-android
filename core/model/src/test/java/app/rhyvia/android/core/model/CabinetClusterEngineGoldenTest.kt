package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.security.MessageDigest

@Serializable
private data class GoldenConstants(
    val clusterPixelRadius: Double,
    val individualMinZoom: Double,
    val colocatedDistanceMeters: Double,
)

@Serializable
private data class GoldenExpectedMarker(
    val kind: String,
    val id: String,
    val lat: Double,
    val lng: Double,
    val badgeLabel: String,
    val venueId: String? = null,
    val slug: String? = null,
    val name: String? = null,
    val cabinetCount: Int? = null,
    val workingCount: Int? = null,
    val inventoryStatus: InventoryStatus? = null,
    val isVerified: Boolean? = null,
    val openReportsCount: Int? = null,
    val totalCabinets: Int? = null,
    val venueCount: Int? = null,
    val unknownInventoryVenueCount: Int? = null,
    val summaryLabel: String? = null,
    val isColocated: Boolean? = null,
    val bounds: ClusterBounds? = null,
    val memberVenueIds: List<String>? = null,
)

@Serializable
private data class GoldenExpectedOutput(
    val engineVersion: Int,
    val zoom: Double,
    val effectiveZoom: Double,
    val totalVenues: Int,
    val totalCabinets: Int,
    val unknownInventoryVenueCount: Int,
    val totalInBounds: Int? = null,
    val truncated: Boolean,
    val isExhaustive: Boolean,
    val filteredByGames: List<String>,
    val workingOnly: Boolean,
    val markers: List<GoldenExpectedMarker>,
)

@Serializable
private data class GoldenScenario(
    val name: String,
    val description: String,
    val input: ClusterInput,
    val expected: GoldenExpectedOutput,
)

@Serializable
private data class GoldenFixtureFile(
    val schemaVersion: Int,
    val engineVersion: Int,
    val constants: GoldenConstants,
    val scenarios: List<GoldenScenario>,
)

class CabinetClusterEngineGoldenTest {
    private val json = Json { ignoreUnknownKeys = false }

    private fun loadFixture(): GoldenFixtureFile {
        val bytes =
            requireNotNull(
                javaClass.classLoader?.getResourceAsStream("fixtures/venue-clustering-golden.v1.json"),
            ) { "Missing shared golden fixture fixtures/venue-clustering-golden.v1.json" }.readBytes()
        val digest =
            MessageDigest
                .getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
        assertThat(digest).isEqualTo("3c0651c9c58ad2e967b62590007ce80209e4b73bbef9981593c14b0c91d82c4c")
        return json.decodeFromString(GoldenFixtureFile.serializer(), bytes.decodeToString())
    }

    @Test
    fun `matches every scenario in shared M3_2 venue-clustering-golden_v1_json fixture exactly`() {
        val fixture = loadFixture()
        assertThat(fixture.schemaVersion).isEqualTo(1)
        assertThat(fixture.engineVersion).isEqualTo(CabinetClusterEngine.CLUSTER_ENGINE_VERSION)
        assertThat(fixture.constants.clusterPixelRadius).isEqualTo(CabinetClusterEngine.CLUSTER_PIXEL_RADIUS)
        assertThat(fixture.constants.individualMinZoom).isEqualTo(CabinetClusterEngine.INDIVIDUAL_MIN_ZOOM)
        assertThat(fixture.constants.colocatedDistanceMeters)
            .isEqualTo(CabinetClusterEngine.COLOCATED_DISTANCE_METERS)
        assertThat(fixture.scenarios.size).isAtLeast(14)

        for (scenario in fixture.scenarios) {
            val actual = CabinetClusterEngine.clusterVenues(scenario.input)
            assertOutputMatches(scenario.name, actual, scenario.expected)
        }
    }

    @Test
    fun `is strictly invariant to input venue ordering`() {
        val fixture = loadFixture()
        val splitScenario =
            fixture.scenarios.first { it.name == "m3_section10_zoom_transition_city_split" }

        val reversed = splitScenario.input.copy(venues = splitScenario.input.venues.reversed())
        val rotated =
            splitScenario.input.copy(
                venues =
                    listOf(
                        splitScenario.input.venues[2],
                        splitScenario.input.venues[0],
                        splitScenario.input.venues[3],
                        splitScenario.input.venues[1],
                    ),
            )

        assertOutputMatches("reversed", CabinetClusterEngine.clusterVenues(reversed), splitScenario.expected)
        assertOutputMatches("rotated", CabinetClusterEngine.clusterVenues(rotated), splitScenario.expected)
    }

    @Test
    fun `builds non-clustered GeoJSON with cabinet sums, unknown badge, and theme colors`() {
        val fixture = loadFixture()
        val mixedScenario = fixture.scenarios.first { it.name == "inventory_status_mixed_cluster" }
        val output = CabinetClusterEngine.clusterVenues(mixedScenario.input)
        val clusterId = output.markers.single().id

        val geoJsonText =
            VenueMarkersGeoJsonBuilder.buildFeatureCollectionJson(
                markers = output.markers,
                selectedMarkerId = clusterId,
                isDarkTheme = false,
            )
        val root = json.parseToJsonElement(geoJsonText).jsonObject
        val features = root["features"]!!.jsonArray
        assertThat(features).hasSize(1)
        val props: JsonObject = features[0].jsonObject["properties"]!!.jsonObject
        assertThat(props["kind"]!!.jsonPrimitive.content).isEqualTo("cluster")
        assertThat(props["badgeLabel"]!!.jsonPrimitive.content).isEqualTo("6")
        assertThat(props["cabinetCount"]!!.jsonPrimitive.int).isEqualTo(6)
        assertThat(props["venueCount"]!!.jsonPrimitive.int).isEqualTo(3)
        assertThat(props["unknownInventoryVenueCount"]!!.jsonPrimitive.int).isEqualTo(1)
        assertThat(props["selected"]!!.jsonPrimitive.boolean).isTrue()
        assertThat(props["radius"]!!.jsonPrimitive.double).isEqualTo(19.0)
    }

    @Test
    fun `validates viewport shift threshold, antimeridian point containment, and slug rules`() {
        val base = ViewportBounds(35.5, 139.5, 35.8, 139.9)
        assertThat(
            VenueDiscoveryGeometry.hasMeaningfulBoundsShift(
                previous = base,
                next = ViewportBounds(35.505, 139.505, 35.805, 139.905),
                previousZoom = 11.0,
                nextZoom = 11.2,
            ),
        ).isFalse()

        assertThat(
            VenueDiscoveryGeometry.hasMeaningfulBoundsShift(
                previous = base,
                next = ViewportBounds(35.62, 139.5, 35.92, 139.9),
                previousZoom = 11.0,
                nextZoom = 11.0,
            ),
        ).isTrue()

        val antimeridian = ViewportBounds(-20.0, 175.0, -15.0, -175.0)
        assertThat(VenueDiscoveryGeometry.containsPoint(antimeridian, -16.8, 179.85)).isTrue()
        assertThat(VenueDiscoveryGeometry.containsPoint(antimeridian, -16.8, -179.85)).isTrue()
        assertThat(VenueDiscoveryGeometry.containsPoint(antimeridian, -16.8, 150.0)).isFalse()

        assertThat(VenueSlugValidator.isValid("round1-shibuya")).isTrue()
        assertThat(VenueSlugValidator.isValid("bad_slug")).isFalse()
        assertThat(VenueSlugValidator.isValid("double--hyphen")).isFalse()
        assertThat(VenueSlugValidator.isValid("a".repeat(81))).isFalse()
    }

    private fun assertOutputMatches(
        scenarioName: String,
        actual: ClusterOutput,
        expected: GoldenExpectedOutput,
    ) {
        assertThat(actual.engineVersion).isEqualTo(expected.engineVersion)
        assertThat(actual.zoom).isEqualTo(expected.zoom)
        assertThat(actual.effectiveZoom).isEqualTo(expected.effectiveZoom)
        assertThat(actual.totalVenues).isEqualTo(expected.totalVenues)
        assertThat(actual.totalCabinets).isEqualTo(expected.totalCabinets)
        assertThat(actual.unknownInventoryVenueCount).isEqualTo(expected.unknownInventoryVenueCount)
        assertThat(actual.totalInBounds).isEqualTo(expected.totalInBounds)
        assertThat(actual.truncated).isEqualTo(expected.truncated)
        assertThat(actual.isExhaustive).isEqualTo(expected.isExhaustive)
        assertThat(actual.filteredByGames).isEqualTo(expected.filteredByGames)
        assertThat(actual.workingOnly).isEqualTo(expected.workingOnly)
        assertThat(actual.markers.size).isEqualTo(expected.markers.size)

        for (i in expected.markers.indices) {
            val act = actual.markers[i]
            val exp = expected.markers[i]
            assertThat(act.kind).isEqualTo(exp.kind)
            assertThat(act.id).isEqualTo(exp.id)
            assertThat(act.lat).isEqualTo(exp.lat)
            assertThat(act.lng).isEqualTo(exp.lng)
            assertThat(act.badgeLabel).isEqualTo(exp.badgeLabel)

            when (act) {
                is VenueClusterMarker -> {
                    assertThat(act.venueId).isEqualTo(exp.venueId)
                    assertThat(act.slug).isEqualTo(exp.slug)
                    assertThat(act.name).isEqualTo(exp.name)
                    assertThat(act.cabinetCount).isEqualTo(exp.cabinetCount)
                    assertThat(act.workingCount).isEqualTo(exp.workingCount)
                    assertThat(act.inventoryStatus).isEqualTo(exp.inventoryStatus)
                    assertThat(act.isVerified).isEqualTo(exp.isVerified)
                    assertThat(act.openReportsCount).isEqualTo(exp.openReportsCount)
                }
                is GroupClusterMarker -> {
                    assertThat(act.totalCabinets).isEqualTo(exp.totalCabinets)
                    assertThat(act.venueCount).isEqualTo(exp.venueCount)
                    assertThat(act.unknownInventoryVenueCount).isEqualTo(exp.unknownInventoryVenueCount)
                    assertThat(act.summaryLabel).isEqualTo(exp.summaryLabel)
                    assertThat(act.isColocated).isEqualTo(exp.isColocated)
                    assertThat(act.bounds).isEqualTo(exp.bounds)
                    assertThat(act.memberVenueIds).isEqualTo(exp.memberVenueIds)
                }
            }
        }
        assertThat(scenarioName).isNotEmpty()
    }
}
