package app.rhyvia.android.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.model.VersionGateDecision

@Composable
internal fun LaunchGateBlockingOverlay(
    state: LaunchGateUiState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (title, body) =
        when (val decision = state.decision) {
            is VersionGateDecision.MaintenanceBlocked ->
                "Maintenance in progress" to decision.message
            is VersionGateDecision.HardUpdateRequired ->
                "Update required" to
                    "Update RHYVIA to build ${decision.minVersionCode} or newer to continue."
            else -> return
        }
    Surface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text = title, style = MaterialTheme.typography.headlineSmall)
            Text(text = body, style = MaterialTheme.typography.bodyMedium)
            if (!state.retryErrorMessage.isNullOrBlank()) {
                Text(
                    text = state.retryErrorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Button(onClick = onRetry, enabled = !state.isChecking) {
                Text(if (state.isChecking) "Checking…" else "Retry")
            }
        }
    }
}

@Composable
internal fun LaunchGateBanner(
    state: LaunchGateUiState,
    onRetry: () -> Unit,
    onDismissSoftUpdate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        state.versionCheckUnavailable ->
            LaunchBannerCard(
                message = "Version check unavailable",
                actionLabel = if (state.isChecking) "Checking…" else "Retry",
                actionEnabled = !state.isChecking,
                onAction = onRetry,
                modifier = modifier,
            )
        state.decision is VersionGateDecision.SoftUpdateRecommended && !state.softUpdateDismissed ->
            LaunchBannerCard(
                message = "A newer RHYVIA version is available.",
                actionLabel = "Dismiss",
                actionEnabled = true,
                onAction = onDismissSoftUpdate,
                modifier = modifier,
            )
    }
}

@Composable
private fun LaunchBannerCard(
    message: String,
    actionLabel: String,
    actionEnabled: Boolean,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onAction, enabled = actionEnabled) {
                Text(actionLabel)
            }
        }
    }
}
