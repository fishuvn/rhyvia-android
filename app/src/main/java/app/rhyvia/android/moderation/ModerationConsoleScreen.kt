package app.rhyvia.android.moderation

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.ContentFlagStatus
import app.rhyvia.android.core.model.ModerationAuditEntry
import app.rhyvia.android.core.model.ModerationContentFlagItem
import app.rhyvia.android.core.model.ModerationProblemReportItem
import app.rhyvia.android.core.model.ModerationTransitionValidator
import app.rhyvia.android.core.model.ModerationVenueRequestItem
import app.rhyvia.android.core.model.ProblemReportStatus
import app.rhyvia.android.core.network.ProblemReportModerationUpdate

@Composable
fun ModerationConsoleScreen(
    state: ModerationUiState,
    callbacks: ModerationConsoleCallbacks,
    modifier: Modifier = Modifier,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = modifier.fillMaxSize()) {
        state.accountSafety.restrictionBanner?.let { banner ->
            StatusPill(label = banner, tone = StatusTone.CRITICAL)
        }
        state.permissionRevokedBanner?.let { banner ->
            StatusPill(label = banner, tone = StatusTone.WARNING)
        }
        ModerationActionBanner(state.actionState, callbacks)

        if (!state.accountSafety.canAccessModeration) {
            PermissionDeniedCard(
                isBanned = state.accountSafety.isBanned,
                isOfflineStale = state.accountSafety.isOfflineStale,
                onRetry = callbacks.onRefresh,
            )
            return
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        ) {
            ModerationQueueTab.entries.forEach { tab ->
                FilterChip(
                    selected = state.activeTab == tab,
                    onClick = { callbacks.onSelectTab(tab) },
                    label = { Text(tabLabel(tab, state)) },
                )
            }
            OutlinedButton(onClick = callbacks.onRefresh) { Text("Refresh") }
        }

        when {
            state.isLoadingQueues -> CircularProgressIndicator()
            state.queueError != null -> {
                StatusPill(label = state.queueError.message, tone = StatusTone.CRITICAL)
                OutlinedButton(onClick = callbacks.onRefresh) { Text("Retry") }
            }
            else -> ModerationTabContent(state = state, callbacks = callbacks)
        }
    }
}

@Composable
private fun ModerationActionBanner(
    actionState: ModerationActionState,
    callbacks: ModerationConsoleCallbacks,
) {
    when (actionState) {
        is ModerationActionState.Succeeded ->
            StatusPill(label = actionState.message, tone = StatusTone.HEALTHY)
        is ModerationActionState.Failed ->
            StatusPill(label = actionState.error.message, tone = StatusTone.CRITICAL)
        is ModerationActionState.StaleRevisionConflict ->
            AlertDialog(
                onDismissRequest = callbacks.onClearActionBanner,
                title = { Text("Venue Modified Since Submission") },
                text = { Text(actionState.message) },
                confirmButton = {
                    Button(
                        onClick = {
                            callbacks.onApproveVenueRequest(
                                actionState.requestId,
                                actionState.reviewNote,
                                actionState.markVerified,
                                true,
                            )
                        },
                    ) {
                        Text("Force Apply")
                    }
                },
                dismissButton = {
                    TextButton(onClick = callbacks.onClearActionBanner) { Text("Cancel") }
                },
            )
        else -> Unit
    }
}

@Composable
private fun PermissionDeniedCard(
    isBanned: Boolean,
    isOfflineStale: Boolean,
    onRetry: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
            val title =
                when {
                    isBanned -> "Account Suspended (Read-Only)"
                    isOfflineStale -> "Verification Required"
                    else -> "Moderator Access Required"
                }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val body =
                when {
                    isBanned -> "Suspended accounts cannot access moderation tools or submit community changes."
                    isOfflineStale -> "Reconnect to verify active moderator permissions before loading queues."
                    else -> "Only verified active moderators and admins can review queues and audit history."
                }
            Text(body, style = MaterialTheme.typography.bodySmall)
            if (!isBanned) {
                OutlinedButton(onClick = onRetry) { Text("Recheck Permissions") }
            }
        }
    }
}

@Composable
private fun ModerationTabContent(
    state: ModerationUiState,
    callbacks: ModerationConsoleCallbacks,
) {
    when (state.activeTab) {
        ModerationQueueTab.VENUE_REQUESTS ->
            VenueRequestsQueue(
                items = state.venueRequests,
                inFlightIds = state.inFlightItemIds,
                onApprove = callbacks.onApproveVenueRequest,
                onReject = callbacks.onRejectVenueRequest,
            )
        ModerationQueueTab.PROBLEM_REPORTS ->
            ProblemReportsQueue(
                items = state.problemReports,
                inFlightIds = state.inFlightItemIds,
                onUpdate = callbacks.onUpdateProblemReport,
            )
        ModerationQueueTab.ABUSE_FLAGS ->
            AbuseFlagsQueue(
                items = state.contentFlags,
                inFlightIds = state.inFlightItemIds,
                onResolve = callbacks.onResolveContentFlag,
            )
        ModerationQueueTab.AUDIT_HISTORY ->
            AuditHistoryFeed(entries = state.auditEntries)
    }
}

@Composable
private fun VenueRequestsQueue(
    items: List<ModerationVenueRequestItem>,
    inFlightIds: Set<String>,
    onApprove: (String, String, Boolean, Boolean) -> Unit,
    onReject: (String, String) -> Unit,
) {
    var pendingRejectId by remember { mutableStateOf<String?>(null) }
    var rejectNote by remember { mutableStateOf("") }

    if (items.isEmpty()) {
        Text("No pending venue change requests.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        items(items, key = { it.id }) { item ->
            val busy = item.id in inFlightIds
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "${item.requestType.label} — ${item.venueName ?: "New Venue"}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Submitted by ${item.submitterUsername ?: "Deleted User"} • ${item.createdAt}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(item.reason, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onApprove(item.id, "", false, false) },
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text("Approve")
                        }
                        OutlinedButton(
                            onClick = {
                                rejectNote = ""
                                pendingRejectId = item.id
                            },
                            enabled = !busy,
                            modifier = Modifier.heightIn(min = 44.dp),
                        ) {
                            Text("Reject")
                        }
                    }
                }
            }
        }
    }

    pendingRejectId?.let { targetId ->
        val valid = ModerationTransitionValidator.validateVenueRequestTransition("pending", "reject", rejectNote) == null
        AlertDialog(
            onDismissRequest = { pendingRejectId = null },
            title = { Text("Reject Venue Change Request") },
            text = {
                OutlinedTextField(
                    value = rejectNote,
                    onValueChange = { rejectNote = it },
                    label = { Text("Rejection reason (min 3 chars)") },
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onReject(targetId, rejectNote)
                        pendingRejectId = null
                    },
                    enabled = valid,
                ) {
                    Text("Confirm Reject")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRejectId = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ProblemReportsQueue(
    items: List<ModerationProblemReportItem>,
    inFlightIds: Set<String>,
    onUpdate: (ProblemReportModerationUpdate) -> Unit,
) {
    var pendingItem by remember { mutableStateOf<ModerationProblemReportItem?>(null) }
    var targetStatus by remember { mutableStateOf(ProblemReportStatus.RESOLVED) }
    var resolutionNote by remember { mutableStateOf("") }
    var autoRestore by remember { mutableStateOf(true) }

    if (items.isEmpty()) {
        Text("No open or acknowledged problem reports.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        items(items, key = { it.id }) { item ->
            val busy = item.id in inFlightIds
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(12.dp)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${item.venueName ?: item.venueId} • ${item.severity.label} • ${item.status.label}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(item.description, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (item.status == ProblemReportStatus.OPEN) {
                            OutlinedButton(
                                onClick = {
                                    onUpdate(
                                        ProblemReportModerationUpdate(
                                            reportId = item.id,
                                            status = ProblemReportStatus.ACKNOWLEDGED,
                                        ),
                                    )
                                },
                                enabled = !busy,
                            ) {
                                Text("Acknowledge")
                            }
                        }
                        Button(
                            onClick = {
                                pendingItem = item
                                targetStatus = ProblemReportStatus.RESOLVED
                                resolutionNote = ""
                                autoRestore = item.cabinetId != null
                            },
                            enabled = !busy,
                        ) {
                            Text("Resolve / Dismiss")
                        }
                    }
                }
            }
        }
    }

    pendingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingItem = null },
            title = { Text("Review Problem Report") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(ProblemReportStatus.RESOLVED, ProblemReportStatus.DISMISSED).forEach { st ->
                            FilterChip(
                                selected = targetStatus == st,
                                onClick = { targetStatus = st },
                                label = { Text(st.label) },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = resolutionNote,
                        onValueChange = { resolutionNote = it },
                        label = { Text("Resolution note (optional, max 1000 chars)") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (item.cabinetId != null && targetStatus == ProblemReportStatus.RESOLVED) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = autoRestore, onCheckedChange = { autoRestore = it })
                            Text("Restore cabinet to working if no other open reports remain")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdate(
                            ProblemReportModerationUpdate(
                                reportId = item.id,
                                status = targetStatus,
                                resolutionNote = resolutionNote,
                                autoRestoreCabinet = autoRestore,
                            ),
                        )
                        pendingItem = null
                    },
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingItem = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun AbuseFlagsQueue(
    items: List<ModerationContentFlagItem>,
    inFlightIds: Set<String>,
    onResolve: (String, ContentFlagStatus, Boolean) -> Unit,
) {
    var confirmHideFlag by remember { mutableStateOf<ModerationContentFlagItem?>(null) }
    if (items.isEmpty()) {
        Text("No open abuse reports.", style = MaterialTheme.typography.bodyMedium)
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        items(items, key = { it.id }) { flag ->
            val busy = flag.id in inFlightIds
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "${flag.targetType.label} • ${flag.targetId.take(8)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Reported by ${flag.reporterUsername ?: "Deleted User"} • ${flag.createdAt}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(flag.reason, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { confirmHideFlag = flag },
                            enabled = !busy,
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                        ) {
                            Text("Resolve & Hide")
                        }
                        OutlinedButton(
                            onClick = { onResolve(flag.id, ContentFlagStatus.RESOLVED, false) },
                            enabled = !busy,
                        ) {
                            Text("Resolve")
                        }
                        TextButton(
                            onClick = { onResolve(flag.id, ContentFlagStatus.DISMISSED, false) },
                            enabled = !busy,
                        ) {
                            Text("Dismiss")
                        }
                    }
                }
            }
        }
    }

    confirmHideFlag?.let { flag ->
        AlertDialog(
            onDismissRequest = { confirmHideFlag = null },
            title = { Text("Hide Flagged ${flag.targetType.label}?") },
            text = { Text("This marks the abuse report resolved and hides the target from public views.") },
            confirmButton = {
                Button(
                    onClick = {
                        onResolve(flag.id, ContentFlagStatus.RESOLVED, true)
                        confirmHideFlag = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) {
                    Text("Hide & Resolve")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmHideFlag = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun AuditHistoryFeed(entries: List<ModerationAuditEntry>) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                text =
                    "Read-only audit log from verified server tables (venue revisions and resolved abuse flags). " +
                        "Standalone forum pin/lock/hide toggles are not yet logged in a separate table.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (entries.isEmpty()) {
            item { Text("No audit history recorded yet.", style = MaterialTheme.typography.bodyMedium) }
        } else {
            items(entries, key = { it.id }) { entry ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "${entry.source.label}: ${entry.actionLabel}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(entry.summary, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = "${entry.actorLabel} • ${entry.occurredAt}",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

private fun tabLabel(
    tab: ModerationQueueTab,
    state: ModerationUiState,
): String =
    when (tab) {
        ModerationQueueTab.VENUE_REQUESTS -> "${tab.label} (${state.venueRequests.size})"
        ModerationQueueTab.PROBLEM_REPORTS -> "${tab.label} (${state.problemReports.size})"
        ModerationQueueTab.ABUSE_FLAGS -> "${tab.label} (${state.contentFlags.size})"
        ModerationQueueTab.AUDIT_HISTORY -> tab.label
    }
