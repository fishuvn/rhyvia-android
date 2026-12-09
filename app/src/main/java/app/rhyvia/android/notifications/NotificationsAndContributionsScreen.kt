package app.rhyvia.android.notifications

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.rhyvia.android.contributions.VenueContributionsUiState
import app.rhyvia.android.core.auth.AuthCallbackOutcome
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.DeepLinkValidator
import app.rhyvia.android.core.model.NotificationItem
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.model.ProblemReportRecord
import app.rhyvia.android.core.model.PushPermissionStatus
import app.rhyvia.android.core.model.RhyviaDeepLink
import app.rhyvia.android.core.model.VenueChangeRequestRecord
import app.rhyvia.android.core.network.OAuthProvider
import app.rhyvia.android.legal.AboutAndLegalSection
import app.rhyvia.android.legal.AboutAppMetadata
import app.rhyvia.android.media.MediaUploadCallbacks
import app.rhyvia.android.media.MediaUploadUiState
import app.rhyvia.android.moderation.ModerationConsoleCallbacks
import app.rhyvia.android.moderation.ModerationConsoleScreen
import app.rhyvia.android.moderation.ModerationUiState
import app.rhyvia.android.profile.ProfileAccountCallbacks
import app.rhyvia.android.profile.ProfileAndAccountUiState
import app.rhyvia.android.profile.ProfileManagementSection

enum class ProfileHubTab(
    val label: String,
) {
    INBOX("Inbox"),
    ACCOUNT("Profile"),
    PREFERENCES("Preferences"),
    CONTRIBUTIONS("Contributions"),
    MODERATION("Moderation"),
    ABOUT("About & Legal"),
}

data class ProfileHubCallbacks(
    val onRefreshInbox: (Boolean) -> Unit,
    val onLoadMoreInbox: () -> Unit,
    val onMarkItemRead: (String) -> Unit,
    val onMarkAllRead: () -> Unit,
    val onOpenDeepLink: (RhyviaDeepLink) -> Unit,
    val onUpdatePreferences: ((NotificationPreferences) -> NotificationPreferences) -> Unit,
    val onPermissionResult: (Boolean) -> Unit,
    val onRefreshContributions: () -> Unit,
    val profileCallbacks: ProfileAccountCallbacks? = null,
    val moderationCallbacks: ModerationConsoleCallbacks? = null,
    val avatarUploadCallbacks: MediaUploadCallbacks? = null,
    val onDismissAuthCallbackOutcome: () -> Unit = {},
    val onStartOAuthSignIn: (OAuthProvider) -> Unit = {},
)

data class ProfileHubState(
    val notifications: NotificationsUiState,
    val push: PushLifecycleUiState,
    val contributions: VenueContributionsUiState,
    val profile: ProfileAndAccountUiState = ProfileAndAccountUiState(),
    val moderation: ModerationUiState = ModerationUiState(),
    val about: AboutAppMetadata? = null,
    val avatarUploadState: MediaUploadUiState = MediaUploadUiState.Idle,
    val authCallbackOutcome: AuthCallbackOutcome = AuthCallbackOutcome.Idle,
    val isAuthConfigured: Boolean = false,
)

@Suppress("LongParameterList")
@Composable
fun ProfileNotificationsAndContributionsScreen(
    state: ProfileHubState,
    callbacks: ProfileHubCallbacks,
    initialTab: ProfileHubTab = ProfileHubTab.INBOX,
    requestedTab: ProfileHubTab? = null,
    onRequestedTabConsumed: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var activeTab by rememberSaveable { mutableStateOf(initialTab) }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            callbacks.onPermissionResult(granted)
        }

    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            activeTab = requestedTab
            if (requestedTab == ProfileHubTab.CONTRIBUTIONS) callbacks.onRefreshContributions()
            if (requestedTab == ProfileHubTab.MODERATION) callbacks.moderationCallbacks?.onRefresh?.invoke()
            onRequestedTabConsumed()
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.fillMaxSize().padding(16.dp),
    ) {
        Text(
            text = "Inbox & Contributions",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        state.moderation.accountSafety.restrictionBanner?.let { banner ->
            StatusPill(label = banner, tone = StatusTone.CRITICAL)
        }
        ProfileTabSelector(
            activeTab = activeTab,
            unreadCount = state.notifications.unreadCount,
            showModeration = state.moderation.accountSafety.canAccessModeration,
            onSelect = { selected ->
                activeTab = selected
                if (selected == ProfileHubTab.CONTRIBUTIONS) callbacks.onRefreshContributions()
                if (selected == ProfileHubTab.MODERATION) callbacks.moderationCallbacks?.onRefresh?.invoke()
            },
        )
        ProfileHubTabBody(
            activeTab = activeTab,
            state = state,
            callbacks = callbacks,
            onLaunchNotificationPermission = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    callbacks.onPermissionResult(true)
                }
            },
        )
    }
}

@Composable
private fun ProfileHubTabBody(
    activeTab: ProfileHubTab,
    state: ProfileHubState,
    callbacks: ProfileHubCallbacks,
    onLaunchNotificationPermission: () -> Unit,
) {
    when (activeTab) {
        ProfileHubTab.INBOX ->
            NotificationsInboxSection(
                state = state.notifications,
                callbacks = callbacks,
            )
        ProfileHubTab.ACCOUNT ->
            callbacks.profileCallbacks?.let { pCallbacks ->
                ProfileManagementSection(
                    state = state.profile,
                    callbacks = pCallbacks,
                    avatarUploadState = state.avatarUploadState,
                    avatarUploadCallbacks = callbacks.avatarUploadCallbacks,
                    authCallbackOutcome = state.authCallbackOutcome,
                    onDismissAuthCallbackOutcome = callbacks.onDismissAuthCallbackOutcome,
                    isAuthConfigured = state.isAuthConfigured,
                    onStartOAuthSignIn = callbacks.onStartOAuthSignIn,
                )
            }
        ProfileHubTab.PREFERENCES ->
            NotificationPreferencesSection(
                state = state.notifications,
                pushState = state.push,
                onRequestPermission = onLaunchNotificationPermission,
                onUpdatePreferences = callbacks.onUpdatePreferences,
            )
        ProfileHubTab.CONTRIBUTIONS ->
            ContributionsHistorySection(
                state = state.contributions,
                onRefresh = callbacks.onRefreshContributions,
            )
        ProfileHubTab.MODERATION ->
            callbacks.moderationCallbacks?.let { mCallbacks ->
                ModerationConsoleScreen(state = state.moderation, callbacks = mCallbacks)
            }
        ProfileHubTab.ABOUT ->
            state.about?.let { aboutMeta ->
                AboutAndLegalSection(metadata = aboutMeta)
            }
    }
}

@Composable
private fun ProfileTabSelector(
    activeTab: ProfileHubTab,
    unreadCount: Int,
    showModeration: Boolean,
    onSelect: (ProfileHubTab) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
    ) {
        ProfileHubTab.entries
            .filter { it != ProfileHubTab.MODERATION || showModeration }
            .forEach { tab ->
                val label =
                    if (tab == ProfileHubTab.INBOX && unreadCount > 0) {
                        "${tab.label} ($unreadCount)"
                    } else {
                        tab.label
                    }
                FilterChip(
                    selected = activeTab == tab,
                    onClick = { onSelect(tab) },
                    label = { Text(label) },
                )
            }
    }
}

@Composable
private fun InboxFilterToolbar(
    state: NotificationsUiState,
    callbacks: ProfileHubCallbacks,
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !state.unreadOnlyFilter,
                onClick = { callbacks.onRefreshInbox(false) },
                label = { Text("All") },
            )
            FilterChip(
                selected = state.unreadOnlyFilter,
                onClick = { callbacks.onRefreshInbox(true) },
                label = { Text("Unread") },
            )
        }
        TextButton(
            onClick = callbacks.onMarkAllRead,
            enabled = state.unreadCount > 0 && !state.isMarkingAllRead,
        ) {
            Text(if (state.isMarkingAllRead) "Marking..." else "Mark all read")
        }
    }
}

@Composable
private fun NotificationsInboxSection(
    state: NotificationsUiState,
    callbacks: ProfileHubCallbacks,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        InboxFilterToolbar(state = state, callbacks = callbacks)
        state.staleBanner?.let { banner -> StatusPill(label = banner, tone = StatusTone.WARNING) }
        state.error?.let { err ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(14.dp)) {
                    Text(err.message, style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { callbacks.onRefreshInbox(state.unreadOnlyFilter) }) {
                        Text("Retry")
                    }
                }
            }
        }
        if (state.isLoading && state.items.isEmpty()) {
            CircularProgressIndicator()
        } else if (state.items.isEmpty()) {
            Text(
                text = "No notifications yet. Replies, mentions, and moderation updates appear here.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                items(state.items, key = { it.id }) { item ->
                    NotificationRowCard(
                        item = item,
                        onClick = {
                            if (item.isUnread) callbacks.onMarkItemRead(item.id)
                            DeepLinkValidator.parse(item.deepLinkPath)?.let(callbacks.onOpenDeepLink)
                        },
                    )
                }
                if (state.hasMore) {
                    item(key = "load_more") {
                        OutlinedButton(
                            onClick = callbacks.onLoadMoreInbox,
                            enabled = !state.isLoadingMore,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) {
                            Text(if (state.isLoadingMore) "Loading..." else "Load more")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationRowCard(
    item: NotificationItem,
    onClick: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth().clickable { onClick() }) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(12.dp)) {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (item.isUnread) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                if (item.isUnread) {
                    StatusPill(label = "Unread", tone = StatusTone.HEALTHY)
                }
            }
            Text(text = item.body, style = MaterialTheme.typography.bodySmall)
            Text(
                text = "${item.type.label} · ${item.createdAt}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NotificationPreferencesSection(
    state: NotificationsUiState,
    pushState: PushLifecycleUiState,
    onRequestPermission: () -> Unit,
    onUpdatePreferences: ((NotificationPreferences) -> NotificationPreferences) -> Unit,
) {
    val prefs = state.preferences
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        PushStatusCard(pushState = pushState, onRequestPermission = onRequestPermission)
        state.preferencesError?.let { err -> StatusPill(label = err.message, tone = StatusTone.CRITICAL) }
        if (prefs == null) {
            Text(
                text = "Sign in to manage notification preferences.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            PreferenceToggleRow(
                title = "Push notifications",
                subtitle = "Master switch for device push alerts.",
                checked = prefs.pushEnabled,
                enabled = !state.isSavingPreferences,
                onCheckedChange = { checked -> onUpdatePreferences { it.copy(pushEnabled = checked) } },
            )
            HorizontalDivider()
            PreferenceToggleRow(
                title = "Forum replies",
                subtitle = "Replies on your threads and comments.",
                checked = prefs.forumReplies,
                enabled = !state.isSavingPreferences && prefs.pushEnabled,
                onCheckedChange = { checked -> onUpdatePreferences { it.copy(forumReplies = checked) } },
            )
            PreferenceToggleRow(
                title = "Forum mentions",
                subtitle = "When someone @mentions your handle.",
                checked = prefs.forumMentions,
                enabled = !state.isSavingPreferences && prefs.pushEnabled,
                onCheckedChange = { checked -> onUpdatePreferences { it.copy(forumMentions = checked) } },
            )
            PreferenceToggleRow(
                title = "Venue submission updates",
                subtitle = "Approval and review decisions on your venue requests.",
                checked = prefs.venueUpdates,
                enabled = !state.isSavingPreferences && prefs.pushEnabled,
                onCheckedChange = { checked -> onUpdatePreferences { it.copy(venueUpdates = checked) } },
            )
            PreferenceToggleRow(
                title = "Problem report updates",
                subtitle = "Moderator updates on cabinet and venue reports.",
                checked = prefs.reportUpdates,
                enabled = !state.isSavingPreferences && prefs.pushEnabled,
                onCheckedChange = { checked -> onUpdatePreferences { it.copy(reportUpdates = checked) } },
            )
            HorizontalDivider()
            Text(
                text = "Account security notices are mandatory and always delivered in-app.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PushStatusCard(
    pushState: PushLifecycleUiState,
    onRequestPermission: () -> Unit,
) {
    val label =
        when (pushState.permissionStatus) {
            PushPermissionStatus.GRANTED ->
                if (pushState.isRegisteredForActiveSession) "Device push active" else "Permission granted"
            PushPermissionStatus.DENIED -> "Push permission denied (enable in Android Settings)"
            PushPermissionStatus.NOT_DETERMINED -> "Push notifications not yet enabled"
            PushPermissionStatus.UNAVAILABLE -> "Push delivery unavailable in this build"
        }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            if (pushState.shouldPromptPermission) {
                Button(onClick = onRequestPermission, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Enable push notifications")
                }
            }
        }
    }
}

@Composable
private fun PreferenceToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleSmall)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
private fun ContributionsHistorySection(
    state: VenueContributionsUiState,
    onRefresh: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxSize()) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("My submissions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            TextButton(onClick = onRefresh) { Text("Refresh") }
        }
        state.historyError?.let { err -> StatusPill(label = err.message, tone = StatusTone.WARNING) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
            items(state.myProblemReports, key = { "rep_${it.id}" }) { report ->
                ProblemReportHistoryCard(report)
            }
            items(state.myVenueChangeRequests, key = { "req_${it.id}" }) { req ->
                VenueChangeHistoryCard(req)
            }
        }
    }
}

@Composable
private fun ProblemReportHistoryCard(report: ProblemReportRecord) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(12.dp)) {
            Text(report.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                "${report.category.label} · ${report.severity.label} · ${report.status.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            report.resolutionNote?.takeIf { it.isNotBlank() }?.let { note ->
                Text("Moderator note: $note", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun VenueChangeHistoryCard(req: VenueChangeRequestRecord) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(12.dp)) {
            Text(req.requestType.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(req.reason, style = MaterialTheme.typography.bodySmall)
            Text(
                "Status: ${req.status.label}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            req.reviewNote?.takeIf { it.isNotBlank() }?.let { note ->
                Text("Review note: $note", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
