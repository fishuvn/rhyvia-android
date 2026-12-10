package app.rhyvia.android.venue

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rhyvia.android.contributions.CabinetConfirmActionButton
import app.rhyvia.android.contributions.CabinetConfirmState
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.CabinetClusterEngine
import app.rhyvia.android.core.model.ClusterFilterOptions
import app.rhyvia.android.core.model.GroupClusterMarker
import app.rhyvia.android.core.model.InventoryStatus
import app.rhyvia.android.core.model.PublicVenueDetailResponse
import app.rhyvia.android.core.model.VenueDiscoveryGeometry
import app.rhyvia.android.core.model.VenueSummary
import app.rhyvia.android.media.MediaUploadCallbacks
import app.rhyvia.android.media.MediaUploadUiState
import app.rhyvia.android.media.VenuePhotoGallerySection

@Composable
fun CabinetCountBadge(
    badgeLabel: String,
    inventoryStatus: InventoryStatus,
    isSelected: Boolean = false,
    isCluster: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val (bg, fg) =
        when {
            isSelected -> MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.onSecondary
            isCluster -> MaterialTheme.colorScheme.onSurface to MaterialTheme.colorScheme.surface
            inventoryStatus == InventoryStatus.UNKNOWN ->
                MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
            inventoryStatus == InventoryStatus.ZERO_CONFIRMED ->
                MaterialTheme.colorScheme.surface to MaterialTheme.colorScheme.onSurface
            else -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.onPrimary
        }

    val unitLabel = if (inventoryStatus == InventoryStatus.UNKNOWN && badgeLabel == "?") "UNK" else "CABS"
    Surface(
        color = bg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier =
            modifier
                .widthIn(min = 48.dp)
                .heightIn(min = 48.dp)
                .semantics(mergeDescendants = true) {
                    contentDescription =
                        if (badgeLabel == "?") {
                            "Inventory unconfirmed"
                        } else {
                            "$badgeLabel cabinets"
                        }
                },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
        ) {
            Text(
                text = badgeLabel,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = fg,
            )
            Text(
                text = unitLabel,
                style = MaterialTheme.typography.labelSmall,
                color = fg.copy(alpha = 0.85f),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VenuePreviewSheetCard(
    venue: VenueSummary,
    state: VenueDiscoveryUiState,
    activeGameNames: List<String>,
    callbacks: VenueDiscoveryCallbacks,
    modifier: Modifier = Modifier,
) {
    val filter = state.activeFilterOptions
    val evaluated = CabinetClusterEngine.computeEffectiveCabinetCount(venue, filter)
    val badgeLabel = CabinetClusterEngine.formatCabinetBadge(evaluated.effectiveCount, evaluated.inventoryStatus)
    val invDesc = VenueDiscoveryGeometry.describeInventoryStatus(evaluated.inventoryStatus, evaluated.effectiveCount)
    val verifiedText = VenueDiscoveryGeometry.formatFreshnessTimestamp(venue.verifiedAt)
    val confirmedText = VenueDiscoveryGeometry.formatFreshnessTimestamp(venue.lastInventoryConfirmedAt)

    Card(
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { contentDescription = "Venue preview: ${venue.name}" },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(14.dp),
        ) {
            VenuePreviewHeader(
                venue = venue,
                badgeLabel = badgeLabel,
                inventoryStatus = evaluated.inventoryStatus,
                onDismiss = callbacks.onDismissPreview,
            )
            if (state.isStaleData) {
                StatusPill(label = "Cached venue summary (stale)", tone = StatusTone.WARNING)
            }
            VenueStatusBadgesRow(venue, invDesc, state.userLocation != null)
            if (activeGameNames.isNotEmpty()) {
                val scopeLabel = if (filter.workingOnly) "working cabinets" else "cabinets"
                Text(
                    text = "Filtered $scopeLabel: ${activeGameNames.joinToString(", ")}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (venue.games.isNotEmpty()) {
                VenueGamesChipStrip(games = venue.games)
            }
            VenueFreshnessBlock(verifiedText = verifiedText, confirmedText = confirmedText)
            Button(
                onClick = { callbacks.onOpenDetail(venue.slug) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) {
                Text("View cabinets & venue details")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VenueGamesChipStrip(games: List<app.rhyvia.android.core.model.VenueGameAggregate>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        games.take(5).forEach { game ->
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(6.dp),
            ) {
                Text(
                    text = "${game.shortName} ${game.workingCount}/${game.cabinetCount}",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun VenuePreviewHeader(
    venue: VenueSummary,
    badgeLabel: String,
    inventoryStatus: InventoryStatus,
    onDismiss: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth(),
    ) {
        CabinetCountBadge(badgeLabel = badgeLabel, inventoryStatus = inventoryStatus)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = venue.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val location =
                listOfNotNull(
                    venue.city.takeIf { it.isNotBlank() },
                    venue.countryCode.takeIf { it.isNotBlank() },
                )
            if (location.isNotEmpty()) {
                Text(
                    text = location.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (venue.address.isNotBlank()) {
                Text(
                    text = venue.address,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(imageVector = Icons.Outlined.Close, contentDescription = "Close venue preview")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VenueStatusBadgesRow(
    venue: VenueSummary,
    invDesc: app.rhyvia.android.core.model.InventoryStatusDescriptor,
    hasUserLocation: Boolean,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val tone =
            when {
                invDesc.isWarning -> StatusTone.WARNING
                invDesc.isHealthy -> StatusTone.HEALTHY
                else -> StatusTone.WARNING
            }
        StatusPill(label = invDesc.label, tone = tone)
        if (venue.isVerified) {
            StatusPill(label = "Verified venue", tone = StatusTone.HEALTHY)
        }
        val dist = venue.distanceKm
        if (hasUserLocation && dist != null && dist.isFinite()) {
            StatusPill(label = "${VenueDiscoveryGeometry.formatDistanceCompact(dist)} away", tone = StatusTone.HEALTHY)
        }
        if (venue.openReportsCount > 0) {
            val reportWord = if (venue.openReportsCount == 1) "report" else "reports"
            StatusPill(label = "${venue.openReportsCount} open $reportWord", tone = StatusTone.WARNING)
        }
    }
}

@Composable
private fun VenueFreshnessBlock(
    verifiedText: String?,
    confirmedText: String?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Moderator verified",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = verifiedText ?: "Not yet verified",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
            )
        }
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = "Inventory confirmed",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = confirmedText ?: "No confirmations yet",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
fun ClusterPreviewSheetCard(
    cluster: GroupClusterMarker,
    members: List<VenueSummary>,
    filter: ClusterFilterOptions,
    activeGameNames: List<String>,
    truncated: Boolean,
    totalInBounds: Int?,
    onSelectVenue: (VenueSummary) -> Unit,
    onZoomIntoCluster: (GroupClusterMarker) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val allUnknown = cluster.totalCabinets == 0 && cluster.unknownInventoryVenueCount == cluster.venueCount
    val heading =
        if (allUnknown) {
            "Unconfirmed inventory cluster"
        } else {
            val cabWord = if (cluster.totalCabinets == 1) "cabinet" else "cabinets"
            "${cluster.totalCabinets} $cabWord"
        }
    val venueWord = if (cluster.venueCount == 1) "venue" else "venues"
    val subLine =
        buildString {
            append("${cluster.venueCount} $venueWord")
            if (cluster.unknownInventoryVenueCount > 0) {
                append(" · ${cluster.unknownInventoryVenueCount} unconfirmed")
            }
        }

    Card(
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
        modifier =
            modifier
                .fillMaxWidth()
                .semantics { contentDescription = "Cluster preview: ${cluster.summaryLabel}" },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(14.dp),
        ) {
            ClusterPreviewHeader(
                cluster = cluster,
                allUnknown = allUnknown,
                heading = heading,
                subLine = subLine,
                activeGameNames = activeGameNames,
                onDismiss = onDismiss,
            )
            if (truncated) {
                val totalNote = totalInBounds?.let { " ($it total)" }.orEmpty()
                StatusPill(
                    label = "More venues exist$totalNote — zoom in to load all results",
                    tone = StatusTone.WARNING,
                )
            }
            ClusterMemberList(members = members, filter = filter, onSelectVenue = onSelectVenue)
            ClusterPreviewFooter(cluster = cluster, onZoomIntoCluster = onZoomIntoCluster)
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun ClusterPreviewHeader(
    cluster: GroupClusterMarker,
    allUnknown: Boolean,
    heading: String,
    subLine: String,
    activeGameNames: List<String>,
    onDismiss: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth(),
    ) {
        CabinetCountBadge(
            badgeLabel = cluster.badgeLabel,
            inventoryStatus = if (allUnknown) InventoryStatus.UNKNOWN else InventoryStatus.CONFIRMED,
            isCluster = true,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(text = heading, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                text = subLine,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (cluster.isColocated) {
                StatusPill(label = "Co-located venues", tone = StatusTone.HEALTHY)
            }
            if (activeGameNames.isNotEmpty()) {
                Text(
                    text = "Game filter: ${activeGameNames.joinToString(", ")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(imageVector = Icons.Outlined.Close, contentDescription = "Close cluster preview")
        }
    }
}

@Composable
private fun ClusterPreviewFooter(
    cluster: GroupClusterMarker,
    onZoomIntoCluster: (GroupClusterMarker) -> Unit,
) {
    if (cluster.isColocated) {
        Text(
            text = "These venues share the same location. Tap one above to inspect cabinets.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Button(
            onClick = { onZoomIntoCluster(cluster) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ZoomIn,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Text("  Zoom into cluster")
        }
    }
}

@Composable
private fun ClusterMemberList(
    members: List<VenueSummary>,
    filter: ClusterFilterOptions,
    onSelectVenue: (VenueSummary) -> Unit,
) {
    val sorted =
        members.sortedWith(
            compareByDescending<VenueSummary> {
                CabinetClusterEngine.computeEffectiveCabinetCount(it, filter).effectiveCount ?: -1
            }.thenBy { it.name },
        )
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp),
    ) {
        items(sorted, key = { it.id }) { venue ->
            val eval = CabinetClusterEngine.computeEffectiveCabinetCount(venue, filter)
            val badge = CabinetClusterEngine.formatCabinetBadge(eval.effectiveCount, eval.inventoryStatus)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onSelectVenue(venue) }
                        .padding(vertical = 4.dp),
            ) {
                CabinetCountBadge(badgeLabel = badge, inventoryStatus = eval.inventoryStatus)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = venue.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text =
                            VenueDiscoveryGeometry
                                .describeInventoryStatus(eval.inventoryStatus, eval.effectiveCount)
                                .label,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            HorizontalDivider()
        }
    }
}

@Suppress("LongParameterList")
@Composable
fun VenueDetailPanel(
    state: VenueDetailSheetState,
    onRetry: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    cabinetConfirmStates: Map<String, CabinetConfirmState> = emptyMap(),
    onConfirmCabinetWorking: ((String) -> Unit)? = null,
    onOpenReportProblem: ((String, String?) -> Unit)? = null,
    onOpenSuggestEdit: ((String) -> Unit)? = null,
    photoUploadHost: VenuePhotoUploadHost? = null,
) {
    when (state) {
        VenueDetailSheetState.Closed -> Unit
        is VenueDetailSheetState.Loading ->
            Card(modifier = modifier.fillMaxWidth()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(16.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text("Loading public venue details...", modifier = Modifier.weight(1f))
                    IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                        Icon(imageVector = Icons.Outlined.Close, contentDescription = "Close venue detail")
                    }
                }
            }
        is VenueDetailSheetState.Error ->
            Card(modifier = modifier.fillMaxWidth()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(16.dp),
                ) {
                    StatusPill(label = state.error.message, tone = StatusTone.CRITICAL)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onRetry(state.slug) }) { Text("Retry") }
                        OutlinedButton(onClick = onClose) { Text("Close") }
                    }
                }
            }
        is VenueDetailSheetState.Loaded ->
            VenueDetailLoadedCard(
                detail = state.detail,
                isStale = state.isStale,
                notice = state.notice,
                onClose = onClose,
                cabinetConfirmStates = cabinetConfirmStates,
                onConfirmCabinetWorking = onConfirmCabinetWorking,
                onOpenReportProblem = onOpenReportProblem,
                onOpenSuggestEdit = onOpenSuggestEdit,
                photoUploadHost = photoUploadHost,
                modifier = modifier,
            )
    }
}

@Suppress("LongParameterList", "LongMethod")
@Composable
private fun VenueDetailLoadedCard(
    detail: PublicVenueDetailResponse,
    isStale: Boolean,
    notice: String?,
    onClose: () -> Unit,
    cabinetConfirmStates: Map<String, CabinetConfirmState>,
    onConfirmCabinetWorking: ((String) -> Unit)?,
    onOpenReportProblem: ((String, String?) -> Unit)?,
    onOpenSuggestEdit: ((String) -> Unit)?,
    photoUploadHost: VenuePhotoUploadHost?,
    modifier: Modifier = Modifier,
) {
    val venue = detail.venue
    val badgeLabel = CabinetClusterEngine.formatCabinetBadge(venue.totalCabinetCount, venue.inventoryStatus)
    val verifiedText = VenueDiscoveryGeometry.formatFreshnessTimestamp(venue.verifiedAt)
    val confirmedText = VenueDiscoveryGeometry.formatFreshnessTimestamp(venue.lastInventoryConfirmedAt)

    Card(
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                CabinetCountBadge(badgeLabel = badgeLabel, inventoryStatus = venue.inventoryStatus)
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = venue.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "${venue.address} · ${venue.city}, ${venue.countryCode}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                    Icon(imageVector = Icons.Outlined.Close, contentDescription = "Close venue detail")
                }
            }
            if (isStale || notice != null) {
                StatusPill(label = notice ?: "Showing cached venue details", tone = StatusTone.WARNING)
            }
            venue.hoursText?.takeIf { it.isNotBlank() }?.let { hours ->
                Text(text = "Hours: $hours", style = MaterialTheme.typography.bodySmall)
            }
            VenueFreshnessBlock(verifiedText = verifiedText, confirmedText = confirmedText)
            VenueDetailContributionActions(
                venueId = venue.id,
                onOpenReportProblem = onOpenReportProblem,
                onOpenSuggestEdit = onOpenSuggestEdit,
            )
            VenueDetailPhotoBlock(
                venueId = venue.id,
                detail = detail,
                photoUploadHost = photoUploadHost,
            )
            Text(
                text = "Cabinets (${venue.workingCabinetCount}/${venue.totalCabinetCount} working)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
            ) {
                items(detail.cabinets, key = { it.id }) { cab ->
                    PublicCabinetRow(
                        cab = cab,
                        confirmState = cabinetConfirmStates[cab.id] ?: CabinetConfirmState.Idle,
                        onConfirmWorking = onConfirmCabinetWorking?.let { handler -> { handler(cab.id) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun PublicCabinetRow(
    cab: app.rhyvia.android.core.model.PublicVenueCabinet,
    confirmState: CabinetConfirmState = CabinetConfirmState.Idle,
    onConfirmWorking: (() -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(10.dp)) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = listOfNotNull(cab.label, cab.versionEdition).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                StatusPill(
                    label = if (cab.isWorking) "Working" else "Check status",
                    tone = if (cab.isWorking) StatusTone.HEALTHY else StatusTone.WARNING,
                )
            }
            Text(
                text =
                    listOfNotNull(
                        cab.game?.shortName,
                        "Payment: ${cab.paymentType.wireValue}",
                        cab.priceAmount?.let { amt ->
                            "${amt.toInt()} ${cab.priceCurrency.orEmpty()}".trim()
                        },
                    ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (onConfirmWorking != null) {
                CabinetConfirmActionButton(confirmState = confirmState, onConfirmClick = onConfirmWorking)
            }
        }
    }
}

@Composable
fun VenueListPanel(
    state: VenueDiscoveryUiState,
    activeGameNames: List<String>,
    callbacks: VenueDiscoveryCallbacks,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxWidth()) {
        when {
            state.isUnconfigured ->
                EmptyStateCard(
                    title = "Venue discovery not configured",
                    body = "Set RHYVIA backend environment configuration to query live arcade venues.",
                    actionLabel = null,
                    onAction = null,
                )
            state.isLoading && state.qualifyingVenues.isEmpty() ->
                Card(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(16.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "Loading venues in this area...",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Fetching arcades and cabinet counts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            state.qualifyingVenues.isEmpty() ->
                VenueEmptyListState(
                    state = state,
                    activeGameNames = activeGameNames,
                    callbacks = callbacks,
                )
            else ->
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    items(state.qualifyingVenues, key = { it.id }) { venue ->
                        VenueListRowCard(
                            venue = venue,
                            state = state,
                            onSelect = { callbacks.onSelectVenue(venue) },
                            onOpenDetail = { callbacks.onOpenDetail(venue.slug) },
                        )
                    }
                }
        }
    }
}

@Composable
private fun VenueEmptyListState(
    state: VenueDiscoveryUiState,
    activeGameNames: List<String>,
    callbacks: VenueDiscoveryCallbacks,
) {
    if (state.error != null) {
        EmptyStateCard(
            title = "Couldn't load venues",
            body = state.error.message,
            actionLabel = "Retry",
            onAction = callbacks.onRefresh,
            secondaryLabel = "Show map",
            onSecondaryAction = { callbacks.onSetViewMode(DiscoveryViewMode.MAP) },
        )
        return
    }
    val title =
        when {
            activeGameNames.isNotEmpty() -> "No venues matching ${activeGameNames.joinToString(", ")}"
            state.hasActiveFilters -> "No matching venues in this area"
            state.searchMode == DiscoverySearchMode.NEARBY -> "No nearby venues found"
            else -> "No venues in this area"
        }
    val body =
        if (state.hasActiveFilters) {
            "Active filters are hiding venues here. Clear filters or pan the map to another area."
        } else {
            "Pan or zoom out on the map to explore another city, or search this area again."
        }
    EmptyStateCard(
        title = title,
        body = body,
        actionLabel = if (state.hasActiveFilters) "Clear filters" else "Search this area",
        onAction = if (state.hasActiveFilters) callbacks.onClearFilters else callbacks.onSearchThisArea,
        secondaryLabel = "Show map",
        onSecondaryAction = { callbacks.onSetViewMode(DiscoveryViewMode.MAP) },
    )
}

@Composable
private fun VenueListRowCard(
    venue: VenueSummary,
    state: VenueDiscoveryUiState,
    onSelect: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val isSelected = state.selectedVenueId == venue.id
    val verified = VenueDiscoveryGeometry.formatFreshnessTimestamp(venue.verifiedAt)
    val confirmed = VenueDiscoveryGeometry.formatFreshnessTimestamp(venue.lastInventoryConfirmedAt)

    Card(
        border = if (isSelected) BorderStroke(2.dp, MaterialTheme.colorScheme.secondary) else null,
        modifier = Modifier.fillMaxWidth().clickable { onSelect() },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(12.dp),
        ) {
            VenueListRowHeader(venue = venue, state = state, isSelected = isSelected)
            if (verified != null || confirmed != null) {
                VenueFreshnessBlock(verifiedText = verified, confirmedText = confirmed)
            }
            VenueListRowActions(onSelect = onSelect, onOpenDetail = onOpenDetail)
        }
    }
}

@Composable
private fun VenueListRowHeader(
    venue: VenueSummary,
    state: VenueDiscoveryUiState,
    isSelected: Boolean,
) {
    val eval = CabinetClusterEngine.computeEffectiveCabinetCount(venue, state.activeFilterOptions)
    val badge = CabinetClusterEngine.formatCabinetBadge(eval.effectiveCount, eval.inventoryStatus)
    val invDesc = VenueDiscoveryGeometry.describeInventoryStatus(eval.inventoryStatus, eval.effectiveCount)

    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth(),
    ) {
        CabinetCountBadge(badgeLabel = badge, inventoryStatus = eval.inventoryStatus, isSelected = isSelected)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = venue.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                text = "${venue.city}, ${venue.countryCode} · ${venue.address}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = invDesc.label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        val dist = venue.distanceKm
        if (state.userLocation != null && dist != null && dist.isFinite()) {
            Text(
                text = VenueDiscoveryGeometry.formatDistanceCompact(dist),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.secondary,
            )
        }
    }
}

@Composable
private fun VenueListRowActions(
    onSelect: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedButton(
            onClick = onSelect,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.MyLocation,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text("  Focus on map")
        }
        Button(
            onClick = onOpenDetail,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
        ) {
            Text("Details")
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun EmptyStateCard(
    title: String,
    body: String,
    actionLabel: String?,
    onAction: (() -> Unit)?,
    secondaryLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    Card(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val hasPrimary = actionLabel != null && onAction != null
            val hasSecondary = secondaryLabel != null && onSecondaryAction != null
            if (hasPrimary || hasSecondary) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (actionLabel != null && onAction != null) {
                        Button(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(actionLabel)
                        }
                    }
                    if (secondaryLabel != null && onSecondaryAction != null) {
                        OutlinedButton(onClick = onSecondaryAction, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(secondaryLabel)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VenueDetailContributionActions(
    venueId: String,
    onOpenReportProblem: ((String, String?) -> Unit)?,
    onOpenSuggestEdit: ((String) -> Unit)?,
) {
    if (onOpenReportProblem == null && onOpenSuggestEdit == null) return
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (onOpenReportProblem != null) {
            OutlinedButton(
                onClick = { onOpenReportProblem(venueId, null) },
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
            ) { Text("Report issue") }
        }
        if (onOpenSuggestEdit != null) {
            OutlinedButton(
                onClick = { onOpenSuggestEdit(venueId) },
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
            ) { Text("Suggest edit") }
        }
    }
}

@Composable
private fun VenueDetailPhotoBlock(
    venueId: String,
    detail: PublicVenueDetailResponse,
    photoUploadHost: VenuePhotoUploadHost?,
) {
    if (detail.photos.isEmpty() && photoUploadHost == null) return
    VenuePhotoGallerySection(
        photos = detail.photos,
        imageCache = photoUploadHost?.imageCache,
        uploadState = photoUploadHost?.uploadState ?: MediaUploadUiState.Idle,
        uploadCallbacks =
            photoUploadHost?.let { host ->
                MediaUploadCallbacks(
                    onSelectPhotoUri = { uri -> host.onSelectPhotoUri(venueId, uri) },
                    onRetryUpload = host.onRetryUpload,
                    onCancelUpload = host.onCancelUpload,
                    onDismissStatus = host.onDismissStatus,
                )
            },
    )
}
