package app.rhyvia.android.navigation

import app.rhyvia.android.core.model.MapStylesConfig
import app.rhyvia.android.core.model.MobileMetaResponse
import app.rhyvia.android.core.model.VersionGateDecision
import app.rhyvia.android.core.model.VersionGateEvaluator
import app.rhyvia.android.core.network.ApiOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LaunchGateUiState(
    val decision: VersionGateDecision = VersionGateDecision.UpToDate,
    val mapStyles: MapStylesConfig? = null,
    val isChecking: Boolean = false,
    val versionCheckUnavailable: Boolean = false,
    val retryErrorMessage: String? = null,
    val softUpdateDismissed: Boolean = false,
) {
    val isBlocking: Boolean
        get() =
            decision is VersionGateDecision.MaintenanceBlocked ||
                decision is VersionGateDecision.HardUpdateRequired
}

/**
 * Evaluates launch-time maintenance and minimum-version gates from `/api/v1/meta`,
 * shares the same successful response's [MapStylesConfig] for map hydration, keeps
 * offline/failed initial launches recoverable, and preserves server-confirmed blocks
 * across subsequent failed retries.
 */
class LaunchGateController(
    private val currentVersionCode: Int,
    private val fetchMeta: suspend () -> ApiOutcome<MobileMetaResponse>,
) {
    private val _state = MutableStateFlow(LaunchGateUiState())
    val state: StateFlow<LaunchGateUiState> = _state.asStateFlow()

    suspend fun refresh() {
        if (_state.value.isChecking) return
        _state.update { it.copy(isChecking = true) }
        when (val outcome = fetchMeta()) {
            is ApiOutcome.Success -> applyMetaSuccess(outcome.data)
            is ApiOutcome.Failure -> applyMetaFailure(outcome.error.message)
        }
    }

    fun dismissSoftUpdate() {
        _state.update { it.copy(softUpdateDismissed = true) }
    }

    private fun applyMetaSuccess(meta: MobileMetaResponse) {
        if (!meta.isAuthoritative) {
            applyMetaFailure("Version check unavailable.")
            return
        }
        val evaluated = VersionGateEvaluator.evaluate(currentVersionCode, meta)
        _state.update { prev ->
            prev.copy(
                decision = evaluated,
                mapStyles = meta.mapStyles,
                isChecking = false,
                versionCheckUnavailable = false,
                retryErrorMessage = null,
                softUpdateDismissed =
                    if (prev.decision == evaluated) prev.softUpdateDismissed else false,
            )
        }
    }

    private fun applyMetaFailure(errorMessage: String) {
        val message = errorMessage.trim().ifEmpty { "Version check unavailable." }
        _state.update { prev ->
            if (prev.isBlocking) {
                prev.copy(
                    isChecking = false,
                    versionCheckUnavailable = false,
                    retryErrorMessage = message,
                )
            } else {
                prev.copy(
                    isChecking = false,
                    versionCheckUnavailable = true,
                    retryErrorMessage = message,
                )
            }
        }
    }
}
