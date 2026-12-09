package app.rhyvia.android.core.model

import kotlinx.serialization.Serializable

@Serializable
data class MobileMetaResponse(
    val apiVersion: Int,
    val canonicalDomain: String,
    val configured: Boolean,
    val minVersion: VersionThreshold,
    val recommendedVersion: VersionThreshold,
    val maintenance: MaintenanceNotice,
    val mapStyles: MapStylesConfig,
    val featureFlags: FeatureFlags,
    val updatedAt: String? = null,
) {
    /**
     * Web `/api/v1/meta` returns HTTP 200 with default values and `updatedAt = null` when its
     * configuration lookup fails, even when `configured` is `true`. Only responses backed by a
     * persisted configuration timestamp are authoritative for clearing or relaxing launch gates.
     */
    val isAuthoritative: Boolean
        get() = configured && !updatedAt.isNullOrBlank()
}

@Serializable
data class VersionThreshold(
    val androidVersionCode: Int,
    val iosBuild: Int,
)

@Serializable
data class MaintenanceNotice(
    val active: Boolean,
    val message: String? = null,
)

@Serializable
data class MapStylesConfig(
    val light: String,
    val dark: String,
)

@Serializable
data class FeatureFlags(
    val notificationsEnabled: Boolean = true,
    val mobileModerationEnabled: Boolean = true,
    val videoReportsEnabled: Boolean = false,
)

sealed interface VersionGateDecision {
    data object UpToDate : VersionGateDecision

    data class SoftUpdateRecommended(
        val recommendedVersionCode: Int,
    ) : VersionGateDecision

    data class HardUpdateRequired(
        val minVersionCode: Int,
    ) : VersionGateDecision

    data class MaintenanceBlocked(
        val message: String,
    ) : VersionGateDecision
}

object VersionGateEvaluator {
    fun evaluate(
        currentVersionCode: Int,
        meta: MobileMetaResponse,
    ): VersionGateDecision {
        if (meta.maintenance.active) {
            return VersionGateDecision.MaintenanceBlocked(
                message =
                    meta.maintenance.message?.takeIf { it.isNotBlank() }
                        ?: "RHYVIA is undergoing brief maintenance. Please try again shortly.",
            )
        }
        if (currentVersionCode < meta.minVersion.androidVersionCode) {
            return VersionGateDecision.HardUpdateRequired(meta.minVersion.androidVersionCode)
        }
        if (currentVersionCode < meta.recommendedVersion.androidVersionCode) {
            return VersionGateDecision.SoftUpdateRecommended(meta.recommendedVersion.androidVersionCode)
        }
        return VersionGateDecision.UpToDate
    }
}

enum class CanonicalErrorCode {
    UNAUTHENTICATED,
    SUSPENDED,
    FORBIDDEN,
    VALIDATION_ERROR,
    NOT_FOUND,
    CONFLICT,
    RATE_LIMITED,
    UPLOAD_EXPIRED,
    UNAVAILABLE,
    INTERNAL_ERROR,
}

data class AppError(
    val code: CanonicalErrorCode,
    val message: String,
    val retryable: Boolean = false,
    val retryAfterSeconds: Int? = null,
)
