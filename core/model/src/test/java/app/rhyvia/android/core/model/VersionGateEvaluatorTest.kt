package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VersionGateEvaluatorTest {
    private fun baseMeta(
        minAndroid: Int = 100,
        recAndroid: Int = 120,
        maintenanceActive: Boolean = false,
        maintenanceMessage: String? = null,
    ) = MobileMetaResponse(
        apiVersion = 1,
        canonicalDomain = "https://rhyvia.fishu.io.vn",
        configured = true,
        minVersion = VersionThreshold(androidVersionCode = minAndroid, iosBuild = 1),
        recommendedVersion = VersionThreshold(androidVersionCode = recAndroid, iosBuild = 1),
        maintenance = MaintenanceNotice(active = maintenanceActive, message = maintenanceMessage),
        mapStyles =
            MapStylesConfig(
                light = "https://tiles.openfreemap.org/styles/liberty",
                dark = "https://tiles.openfreemap.org/styles/dark",
            ),
        featureFlags = FeatureFlags(),
    )

    @Test
    fun `blocks immediately when maintenance is active`() {
        val result =
            VersionGateEvaluator.evaluate(
                currentVersionCode = 999,
                meta = baseMeta(maintenanceActive = true, maintenanceMessage = "Database upgrade"),
            )
        assertThat(result).isEqualTo(VersionGateDecision.MaintenanceBlocked("Database upgrade"))
    }

    @Test
    fun `requires hard update below minimum version code`() {
        val result = VersionGateEvaluator.evaluate(currentVersionCode = 99, meta = baseMeta())
        assertThat(result).isEqualTo(VersionGateDecision.HardUpdateRequired(100))
    }

    @Test
    fun `recommends soft update between minimum and recommended version codes`() {
        val result = VersionGateEvaluator.evaluate(currentVersionCode = 110, meta = baseMeta())
        assertThat(result).isEqualTo(VersionGateDecision.SoftUpdateRecommended(120))
    }

    @Test
    fun `returns up to date when current version meets recommended version`() {
        val result = VersionGateEvaluator.evaluate(currentVersionCode = 120, meta = baseMeta())
        assertThat(result).isEqualTo(VersionGateDecision.UpToDate)
    }
}
