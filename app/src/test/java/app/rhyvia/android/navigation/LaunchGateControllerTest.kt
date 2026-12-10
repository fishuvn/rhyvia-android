package app.rhyvia.android.navigation

import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.FeatureFlags
import app.rhyvia.android.core.model.MaintenanceNotice
import app.rhyvia.android.core.model.MapStylesConfig
import app.rhyvia.android.core.model.MobileMetaResponse
import app.rhyvia.android.core.model.VersionGateDecision
import app.rhyvia.android.core.model.VersionThreshold
import app.rhyvia.android.core.network.ApiOutcome
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class LaunchGateControllerTest {
    private fun meta(
        minVersionCode: Int = 1,
        recommendedVersionCode: Int = 1,
        maintenanceActive: Boolean = false,
        maintenanceMessage: String? = null,
        mapStyles: MapStylesConfig =
            MapStylesConfig(
                light = "https://tiles.openfreemap.org/styles/liberty",
                dark = "https://tiles.openfreemap.org/styles/dark",
            ),
    ): MobileMetaResponse =
        MobileMetaResponse(
            apiVersion = 1,
            canonicalDomain = "https://rhyvia.fishu.io.vn",
            configured = true,
            minVersion = VersionThreshold(androidVersionCode = minVersionCode, iosBuild = 1),
            recommendedVersion = VersionThreshold(androidVersionCode = recommendedVersionCode, iosBuild = 1),
            maintenance = MaintenanceNotice(active = maintenanceActive, message = maintenanceMessage),
            mapStyles = mapStyles,
            featureFlags = FeatureFlags(),
            updatedAt = "2026-12-10T00:00:00Z",
        )

    private fun styles(tag: String): MapStylesConfig =
        MapStylesConfig(
            light = "https://tiles.openfreemap.org/styles/$tag-light",
            dark = "https://tiles.openfreemap.org/styles/$tag-dark",
        )

    private fun fallbackMeta(configured: Boolean = true): MobileMetaResponse =
        meta().copy(
            configured = configured,
            updatedAt = null,
        )

    @Test
    fun `initial offline and 503 failures stay recoverable and retry hydrates decision and map styles`() =
        runTest {
            val responses =
                ArrayDeque<ApiOutcome<MobileMetaResponse>>(
                    listOf(
                        ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Offline", retryable = true)),
                        ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "HTTP 503", retryable = true)),
                        ApiOutcome.Success(
                            meta(
                                recommendedVersionCode = 3,
                                mapStyles =
                                    MapStylesConfig(
                                        light = "https://tiles.openfreemap.org/styles/custom-light",
                                        dark = "https://tiles.openfreemap.org/styles/custom-dark",
                                    ),
                            ),
                        ),
                    ),
                )
            val controller = LaunchGateController(currentVersionCode = 1) { responses.removeFirst() }

            controller.refresh()
            assertThat(controller.state.value.versionCheckUnavailable).isTrue()
            assertThat(controller.state.value.isBlocking).isFalse()
            assertThat(controller.state.value.decision).isEqualTo(VersionGateDecision.UpToDate)
            assertThat(controller.state.value.mapStyles).isNull()

            controller.refresh()
            assertThat(controller.state.value.versionCheckUnavailable).isTrue()
            assertThat(controller.state.value.isBlocking).isFalse()

            controller.refresh()
            assertThat(controller.state.value.versionCheckUnavailable).isFalse()
            assertThat(controller.state.value.decision)
                .isEqualTo(VersionGateDecision.SoftUpdateRecommended(3))
            assertThat(controller.state.value.mapStyles?.light)
                .isEqualTo("https://tiles.openfreemap.org/styles/custom-light")

            controller.dismissSoftUpdate()
            assertThat(controller.state.value.softUpdateDismissed).isTrue()
        }

    @Test
    fun `preserves server-confirmed maintenance block through failed retry and clears on recovery`() =
        runTest {
            val responses =
                ArrayDeque<ApiOutcome<MobileMetaResponse>>(
                    listOf(
                        ApiOutcome.Success(meta(maintenanceActive = true, maintenanceMessage = "DB upgrade")),
                        ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "HTTP 503", retryable = true)),
                        ApiOutcome.Success(meta(maintenanceActive = false)),
                    ),
                )
            val controller = LaunchGateController(currentVersionCode = 2) { responses.removeFirst() }

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isTrue()
            assertThat(controller.state.value.decision)
                .isEqualTo(VersionGateDecision.MaintenanceBlocked("DB upgrade"))

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isTrue()
            assertThat(controller.state.value.decision)
                .isEqualTo(VersionGateDecision.MaintenanceBlocked("DB upgrade"))
            assertThat(controller.state.value.retryErrorMessage).isEqualTo("HTTP 503")
            assertThat(controller.state.value.versionCheckUnavailable).isFalse()

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isFalse()
            assertThat(controller.state.value.decision).isEqualTo(VersionGateDecision.UpToDate)
            assertThat(controller.state.value.retryErrorMessage).isNull()
        }

    @Test
    fun `preserves server-confirmed hard update block through failed retry`() =
        runTest {
            val responses =
                ArrayDeque<ApiOutcome<MobileMetaResponse>>(
                    listOf(
                        ApiOutcome.Success(meta(minVersionCode = 5, recommendedVersionCode = 5)),
                        ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "No network", retryable = true)),
                    ),
                )
            val controller = LaunchGateController(currentVersionCode = 2) { responses.removeFirst() }

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isTrue()
            assertThat(controller.state.value.decision).isEqualTo(VersionGateDecision.HardUpdateRequired(5))

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isTrue()
            assertThat(controller.state.value.decision).isEqualTo(VersionGateDecision.HardUpdateRequired(5))
            assertThat(controller.state.value.retryErrorMessage).isEqualTo("No network")
        }

    @Test
    fun `treats fallback metadata as unavailable and preserves confirmed block and map styles until authoritative`() =
        runTest {
            val confirmedStyles = styles("confirmed")
            val clearedStyles = styles("cleared")
            val maintMeta =
                meta(maintenanceActive = true, maintenanceMessage = "Maintenance", mapStyles = confirmedStyles)
            val clearMeta =
                meta(maintenanceActive = false, mapStyles = clearedStyles).copy(updatedAt = "2026-12-10T00:05:00Z")
            val responses =
                ArrayDeque<ApiOutcome<MobileMetaResponse>>(
                    listOf(
                        ApiOutcome.Success(fallbackMeta(configured = true)),
                        ApiOutcome.Success(maintMeta),
                        ApiOutcome.Success(fallbackMeta(configured = true)),
                        ApiOutcome.Success(fallbackMeta(configured = false)),
                        ApiOutcome.Success(clearMeta),
                    ),
                )
            val controller = LaunchGateController(currentVersionCode = 2) { responses.removeFirst() }

            controller.refresh()
            assertThat(controller.state.value.versionCheckUnavailable).isTrue()
            assertThat(controller.state.value.isBlocking).isFalse()
            assertThat(controller.state.value.mapStyles).isNull()

            controller.refresh()
            assertThat(controller.state.value.decision)
                .isEqualTo(VersionGateDecision.MaintenanceBlocked("Maintenance"))
            assertThat(controller.state.value.mapStyles).isEqualTo(confirmedStyles)

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isTrue()
            assertThat(controller.state.value.decision)
                .isEqualTo(VersionGateDecision.MaintenanceBlocked("Maintenance"))
            assertThat(controller.state.value.mapStyles).isEqualTo(confirmedStyles)
            assertThat(controller.state.value.retryErrorMessage).isEqualTo("Version check unavailable.")

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isTrue()
            assertThat(controller.state.value.mapStyles).isEqualTo(confirmedStyles)

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isFalse()
            assertThat(controller.state.value.versionCheckUnavailable).isFalse()
            assertThat(controller.state.value.decision).isEqualTo(VersionGateDecision.UpToDate)
            assertThat(controller.state.value.mapStyles).isEqualTo(clearedStyles)
        }

    @Test
    fun `preserves hard update block on fallback metadata until authoritative response lifts it`() =
        runTest {
            val confirmedStyles =
                MapStylesConfig(
                    light = "https://tiles.openfreemap.org/styles/hard-light",
                    dark = "https://tiles.openfreemap.org/styles/hard-dark",
                )
            val responses =
                ArrayDeque<ApiOutcome<MobileMetaResponse>>(
                    listOf(
                        ApiOutcome.Success(
                            meta(minVersionCode = 5, recommendedVersionCode = 5, mapStyles = confirmedStyles),
                        ),
                        ApiOutcome.Success(fallbackMeta(configured = true)),
                        ApiOutcome.Success(
                            meta(minVersionCode = 1, recommendedVersionCode = 1)
                                .copy(updatedAt = "2026-12-10T01:00:00Z"),
                        ),
                    ),
                )
            val controller = LaunchGateController(currentVersionCode = 2) { responses.removeFirst() }

            controller.refresh()
            assertThat(controller.state.value.decision).isEqualTo(VersionGateDecision.HardUpdateRequired(5))
            assertThat(controller.state.value.mapStyles).isEqualTo(confirmedStyles)

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isTrue()
            assertThat(controller.state.value.decision).isEqualTo(VersionGateDecision.HardUpdateRequired(5))
            assertThat(controller.state.value.mapStyles).isEqualTo(confirmedStyles)

            controller.refresh()
            assertThat(controller.state.value.isBlocking).isFalse()
            assertThat(controller.state.value.decision).isEqualTo(VersionGateDecision.UpToDate)
        }
}
