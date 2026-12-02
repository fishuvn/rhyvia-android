package app.rhyvia.android.navigation

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.rhyvia.android.BuildConfig
import app.rhyvia.android.catalog.CatalogViewModel
import app.rhyvia.android.catalog.GamesDirectoryCallbacks
import app.rhyvia.android.catalog.GamesDirectoryScreen
import app.rhyvia.android.catalog.SongsBrowserCallbacks
import app.rhyvia.android.catalog.SongsBrowserScreen
import app.rhyvia.android.contributions.ProblemReportDialog
import app.rhyvia.android.contributions.VenueChangeRequestDialog
import app.rhyvia.android.contributions.VenueContributionsViewModel
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.RhyviaDeepLink
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.model.VenueChangeRequestType
import app.rhyvia.android.core.network.RhyviaEnvironment
import app.rhyvia.android.forum.ForumCallbacks
import app.rhyvia.android.forum.ForumScreen
import app.rhyvia.android.forum.ForumViewModel
import app.rhyvia.android.legal.AboutAppMetadata
import app.rhyvia.android.moderation.AbuseReportDialog
import app.rhyvia.android.moderation.ModerationConsoleCallbacks
import app.rhyvia.android.moderation.ModerationViewModel
import app.rhyvia.android.notifications.NotificationsViewModel
import app.rhyvia.android.notifications.ProfileHubCallbacks
import app.rhyvia.android.notifications.ProfileHubState
import app.rhyvia.android.notifications.ProfileNotificationsAndContributionsScreen
import app.rhyvia.android.profile.ProfileAccountCallbacks
import app.rhyvia.android.profile.ProfileAndAccountViewModel
import app.rhyvia.android.venue.VenueDiscoveryCallbacks
import app.rhyvia.android.venue.VenueDiscoveryScreen
import app.rhyvia.android.venue.VenueDiscoveryViewModel

/**
 * Material 3 Adaptive navigation shell:
 * - Compact phone -> bottom NavigationBar
 * - Medium / Expanded tablet -> NavigationRail / NavigationDrawer
 * - Wires Map (M3), Games & Songs (M2), Community Forum (M5), and Profile/Inbox/Account (M4-M5).
 */
@Suppress("LongParameterList", "UnusedParameter")
@Composable
fun RhyviaAdaptiveShell(
    environmentName: String,
    webOrigin: String,
    lastAuthCallback: AuthCallbackResult,
    modifier: Modifier = Modifier,
    incomingDeepLink: RhyviaDeepLink? = null,
    onDeepLinkConsumed: () -> Unit = {},
    catalogViewModel: CatalogViewModel = hiltViewModel(),
    forumViewModel: ForumViewModel = hiltViewModel(),
) {
    var selected by rememberSaveable { mutableStateOf(TopLevelDestination.MAP) }

    val handleDeepLink: (RhyviaDeepLink) -> Unit = { link ->
        when (link) {
            RhyviaDeepLink.Map -> selected = TopLevelDestination.MAP
            is RhyviaDeepLink.VenueDetail -> selected = TopLevelDestination.MAP
            RhyviaDeepLink.Songs -> selected = TopLevelDestination.SONGS
            is RhyviaDeepLink.ForumThread -> {
                selected = TopLevelDestination.COMMUNITY
                forumViewModel.openThread(link.threadId, link.postId)
            }
            is RhyviaDeepLink.Profile -> selected = TopLevelDestination.PROFILE
        }
    }

    LaunchedEffect(incomingDeepLink) {
        if (incomingDeepLink != null) {
            handleDeepLink(incomingDeepLink)
            onDeepLinkConsumed()
        }
    }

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
            RhyviaDestinationContent(
                selected = selected,
                catalogViewModel = catalogViewModel,
                forumViewModel = forumViewModel,
                onNavigateToSongs = { selected = TopLevelDestination.SONGS },
                onOpenDeepLink = handleDeepLink,
                modifier = Modifier.padding(innerPadding),
            )
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun RhyviaDestinationContent(
    selected: TopLevelDestination,
    catalogViewModel: CatalogViewModel,
    forumViewModel: ForumViewModel,
    onNavigateToSongs: () -> Unit,
    onOpenDeepLink: (RhyviaDeepLink) -> Unit,
    modifier: Modifier = Modifier,
) {
    val catalogState by catalogViewModel.uiState.collectAsStateWithLifecycle()

    when (selected) {
        TopLevelDestination.MAP ->
            VenueDiscoveryRoute(
                games = catalogState.allGames,
                modifier = modifier,
            )
        TopLevelDestination.GAMES ->
            GamesDirectoryScreen(
                searchQuery = catalogState.gameSearchQuery,
                state = catalogState.gamesState,
                callbacks =
                    GamesDirectoryCallbacks(
                        onSearchQueryChange = catalogViewModel.controller::updateGameSearchQuery,
                        onRefresh = { catalogViewModel.controller.loadGames(forceRefresh = true) },
                        onGameClick = { game ->
                            catalogViewModel.controller.openGameSongs(game.slug)
                            onNavigateToSongs()
                        },
                    ),
                modifier = modifier,
            )
        TopLevelDestination.SONGS ->
            SongsBrowserScreen(
                state = catalogState,
                callbacks = rememberSongsCallbacks(catalogViewModel),
                modifier = modifier,
            )
        TopLevelDestination.COMMUNITY ->
            ForumRoute(
                forumViewModel = forumViewModel,
                modifier = modifier,
            )
        TopLevelDestination.PROFILE ->
            ProfileHubRoute(
                onOpenDeepLink = onOpenDeepLink,
                modifier = modifier,
            )
    }
}

@Composable
private fun ForumRoute(
    forumViewModel: ForumViewModel,
    modifier: Modifier = Modifier,
    moderationViewModel: ModerationViewModel = hiltViewModel(),
) {
    val forumState by forumViewModel.uiState.collectAsStateWithLifecycle()
    val modState by moderationViewModel.uiState.collectAsStateWithLifecycle()
    ForumScreen(
        state = forumState,
        callbacks =
            ForumCallbacks(
                onRefresh = forumViewModel::refreshThreads,
                onSelectCategory = forumViewModel::selectCategory,
                onSearchQueryChange = forumViewModel::updateSearchQuery,
                onSelectSort = forumViewModel::selectSort,
                onLoadMoreThreads = forumViewModel::loadMoreThreads,
                onOpenThread = { id -> forumViewModel.openThread(id) },
                onCloseThread = forumViewModel::closeThreadDetail,
                onLoadMorePosts = forumViewModel::loadMorePosts,
                onClearHighlight = forumViewModel::clearTargetPostHighlight,
                onStartThreadDraft = forumViewModel::startThreadDraft,
                onUpdateThreadDraft = forumViewModel::updateThreadDraft,
                onSubmitThread = forumViewModel::submitThread,
                onUpdateReplyDraft = forumViewModel::updateReplyDraft,
                onSubmitReply = forumViewModel::submitReply,
                accountSafety = modState.accountSafety,
                onReportTarget = { targetType, targetId, available ->
                    moderationViewModel.startAbuseReport(
                        AbuseReportDraft(
                            targetType = targetType,
                            targetId = targetId,
                            targetAvailable = available,
                        ),
                    )
                },
                onModerateThread = { threadId, patch ->
                    moderationViewModel.moderateForumThread(threadId, patch) {
                        forumViewModel.openThread(threadId)
                    }
                },
                onModeratePost = { postId, isHidden ->
                    moderationViewModel.moderateForumPost(postId, isHidden) {
                        forumState.activeDetail?.threadId?.let { tid -> forumViewModel.openThread(tid) }
                    }
                },
            ),
        modifier = modifier,
    )
    modState.abuseReportDraft?.let { draft ->
        AbuseReportDialog(
            draft = draft,
            submissionState = modState.abuseReportState,
            onUpdateDraft = moderationViewModel::updateAbuseReportDraft,
            onSubmit = moderationViewModel::submitAbuseReport,
            onDismiss = moderationViewModel::dismissAbuseReport,
        )
    }
}

@Composable
private fun ProfileHubRoute(
    onOpenDeepLink: (RhyviaDeepLink) -> Unit,
    modifier: Modifier = Modifier,
    notificationsViewModel: NotificationsViewModel = hiltViewModel(),
    contributionsViewModel: VenueContributionsViewModel = hiltViewModel(),
    profileViewModel: ProfileAndAccountViewModel = hiltViewModel(),
) {
    val moderationViewModel: ModerationViewModel = hiltViewModel()
    val notificationsState by notificationsViewModel.uiState.collectAsStateWithLifecycle()
    val pushState by notificationsViewModel.pushState.collectAsStateWithLifecycle()
    val contributionsState by contributionsViewModel.uiState.collectAsStateWithLifecycle()
    val profileState by profileViewModel.uiState.collectAsStateWithLifecycle()
    val moderationState by moderationViewModel.uiState.collectAsStateWithLifecycle()
    ProfileNotificationsAndContributionsScreen(
        state =
            ProfileHubState(
                notifications = notificationsState,
                push = pushState,
                contributions = contributionsState,
                profile = profileState,
                moderation = moderationState,
                about =
                    AboutAppMetadata(
                        versionName = BuildConfig.VERSION_NAME,
                        versionCode = BuildConfig.VERSION_CODE,
                        environment =
                            RhyviaEnvironment(
                                name = BuildConfig.RHYVIA_ENV_NAME,
                                webOrigin = BuildConfig.RHYVIA_WEB_ORIGIN,
                                supabaseUrl = BuildConfig.SUPABASE_URL,
                                supabaseAnonKey = BuildConfig.SUPABASE_ANON_KEY,
                                oauthCallbackScheme = BuildConfig.OAUTH_CALLBACK_SCHEME,
                                supportUrl = BuildConfig.SUPPORT_URL,
                                supportEmail = BuildConfig.SUPPORT_EMAIL,
                            ),
                    ),
            ),
        callbacks =
            ProfileHubCallbacks(
                onRefreshInbox = { unreadOnly -> notificationsViewModel.refresh(unreadOnly) },
                onLoadMoreInbox = notificationsViewModel::loadMore,
                onMarkItemRead = notificationsViewModel::markRead,
                onMarkAllRead = notificationsViewModel::markAllRead,
                onOpenDeepLink = onOpenDeepLink,
                onUpdatePreferences = notificationsViewModel::updatePreferences,
                onPermissionResult = notificationsViewModel::onNotificationPermissionResult,
                onRefreshContributions = contributionsViewModel::loadHistory,
                profileCallbacks =
                    ProfileAccountCallbacks(
                        onRefreshProfile = profileViewModel::refreshProfile,
                        onUpdateDraft = profileViewModel::updateDraft,
                        onSaveProfile = profileViewModel::saveProfile,
                        onSignOut = profileViewModel::signOut,
                        onDeleteAccount = profileViewModel::deleteAccount,
                    ),
                moderationCallbacks =
                    ModerationConsoleCallbacks(
                        onSelectTab = moderationViewModel::selectTab,
                        onRefresh = moderationViewModel::refreshQueues,
                        onApproveVenueRequest = moderationViewModel::approveVenueRequest,
                        onRejectVenueRequest = moderationViewModel::rejectVenueRequest,
                        onUpdateProblemReport = moderationViewModel::updateProblemReport,
                        onResolveContentFlag = moderationViewModel::resolveContentFlag,
                        onClearActionBanner = moderationViewModel::clearActionBanner,
                    ),
            ),
        modifier = modifier,
    )
}

@Composable
private fun VenueDiscoveryRoute(
    games: List<app.rhyvia.android.core.model.Game>,
    modifier: Modifier = Modifier,
    venueDiscoveryViewModel: VenueDiscoveryViewModel = hiltViewModel(),
    contributionsViewModel: VenueContributionsViewModel = hiltViewModel(),
) {
    val venueState by venueDiscoveryViewModel.uiState.collectAsStateWithLifecycle()
    val contribState by contributionsViewModel.uiState.collectAsStateWithLifecycle()
    var showReportDialog by rememberSaveable { mutableStateOf(false) }
    var showChangeDialog by rememberSaveable { mutableStateOf(false) }

    VenueDiscoveryScreen(
        state = venueState,
        games = games,
        callbacks = rememberVenueCallbacks(venueDiscoveryViewModel),
        cabinetConfirmStates = contribState.cabinetConfirmStates,
        onConfirmCabinetWorking = contributionsViewModel::confirmCabinetWorking,
        onOpenReportProblem = { venueId, cabinetId ->
            contributionsViewModel.startProblemReport(venueId = venueId, cabinetId = cabinetId)
            showReportDialog = true
        },
        onOpenSuggestEdit = { venueId ->
            contributionsViewModel.startVenueChange(
                VenueChangeRequestDraft(
                    requestType = VenueChangeRequestType.UPDATE_VENUE,
                    venueId = venueId,
                ),
            )
            showChangeDialog = true
        },
        modifier = modifier,
    )
    if (showReportDialog) {
        contribState.problemReportDraft?.let { draft ->
            ProblemReportDialog(
                draft = draft,
                submissionState = contribState.problemReportState,
                onUpdateDraft = contributionsViewModel::updateProblemReport,
                onSubmit = contributionsViewModel::submitProblemReport,
                onDismiss = { showReportDialog = false },
            )
        }
    }
    if (showChangeDialog) {
        contribState.venueChangeDraft?.let { draft ->
            VenueChangeRequestDialog(
                draft = draft,
                submissionState = contribState.venueChangeState,
                onUpdateDraft = contributionsViewModel::updateVenueChange,
                onSubmit = contributionsViewModel::submitVenueChange,
                onDismiss = { showChangeDialog = false },
            )
        }
    }
}

private fun rememberVenueCallbacks(viewModel: VenueDiscoveryViewModel): VenueDiscoveryCallbacks =
    VenueDiscoveryCallbacks(
        onViewportChanged = viewModel.controller::onViewportChanged,
        onSearchThisArea = viewModel.controller::searchThisArea,
        onRefresh = viewModel.controller::refresh,
        onLocateMe = viewModel.controller::locateMeOnce,
        onLocationPermissionDenied = viewModel.controller::onLocationPermissionDenied,
        onReturnToUserLocation = viewModel.controller::returnToUserLocation,
        onSetViewMode = viewModel.controller::setViewMode,
        onToggleGame = viewModel.controller::toggleGameFilter,
        onToggleVerifiedOnly = viewModel.controller::toggleVerifiedOnly,
        onToggleWorkingOnly = viewModel.controller::toggleWorkingOnly,
        onUpdateMinCabinets = viewModel.controller::updateMinCabinets,
        onUpdateStatusFilter = viewModel.controller::updateStatusFilter,
        onClearFilters = viewModel.controller::clearAllFilters,
        onSelectMarker = viewModel.controller::selectMarker,
        onSelectVenue = { venue -> viewModel.controller.selectVenue(venue, focusCamera = true) },
        onZoomIntoCluster = viewModel.controller::zoomIntoCluster,
        onDismissPreview = viewModel.controller::dismissPreview,
        onOpenDetail = { slug -> viewModel.controller.openVenueDetail(slug, forceRefresh = false) },
        onRetryDetail = { slug -> viewModel.controller.openVenueDetail(slug, forceRefresh = true) },
        onCloseDetail = viewModel.controller::closeVenueDetail,
    )

private fun rememberSongsCallbacks(viewModel: CatalogViewModel): SongsBrowserCallbacks =
    SongsBrowserCallbacks(
        onQueryTextChange = viewModel.controller::updateSongQueryText,
        onUpdateFilters = viewModel.controller::updateSongFilters,
        onSortSelect = viewModel.controller::updateSongSort,
        onClearFilters = viewModel.controller::clearSongFilters,
        onRetry = { viewModel.controller.searchSongs() },
        onGoToPage = viewModel.controller::goToPage,
        onSelectSong = viewModel.controller::selectSong,
        onClearSelectedSong = viewModel.controller::clearSelectedSong,
        onSelectChart = viewModel.controller::selectChart,
    )
