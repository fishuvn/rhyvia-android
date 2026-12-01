package app.rhyvia.android.navigation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone

/**
 * Material 3 Adaptive navigation shell:
 * - Compact phone -> bottom NavigationBar
 * - Medium / Expanded tablet -> NavigationRail / NavigationDrawer
 */
@Composable
fun RhyviaAdaptiveShell(
    environmentName: String,
    webOrigin: String,
    lastAuthCallback: AuthCallbackResult,
    modifier: Modifier = Modifier,
) {
    var selected by rememberSaveable { mutableStateOf(TopLevelDestination.MAP) }

    NavigationSuiteScaffold(
        modifier = modifier,
        navigationSuiteItems = {
            TopLevelDestination.entries.forEach { destination ->
                item(
                    selected = selected == destination,
                    onClick = { selected = destination },
                    icon = { Icon(imageVector = destination.icon, contentDescription = destination.label) },
                    label = { Text(destination.label) },
                )
            }
        },
    ) {
        Scaffold { innerPadding ->
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(20.dp),
            ) {
                Text(
                    text = "RHYVIA · ${selected.label}",
                    style = MaterialTheme.typography.headlineMedium,
                )
                StatusPill(
                    label = "M1 Foundation · ${selected.milestoneTarget} Feature Target",
                    tone = StatusTone.HEALTHY,
                )
                Card {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(16.dp),
                    ) {
                        Text(
                            text = "Environment: $environmentName ($webOrigin)",
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Text(
                            text = "Auth callback state: ${lastAuthCallback::class.simpleName}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text =
                                "Full ${selected.label} flows are intentionally scheduled for " +
                                    "${selected.milestoneTarget}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
