package app.rhyvia.android.navigation

import android.content.Context
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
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
import androidx.compose.ui.platform.LocalContext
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
import app.rhyvia.android.core.auth.AuthCallbackOutcome
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.auth.AuthState
import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.Game
import app.rhyvia.android.core.model.MapStylesConfig
import app.rhyvia.android.core.model.MediaPurpose
import app.rhyvia.android.core.model.RhyviaDeepLink
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.model.VenueChangeRequestType
import app.rhyvia.android.core.network.OAuthProvider
import app.rhyvia.android.core.network.RhyviaEnvironment
import app.rhyvia.android.forum.ForumCallbacks
import app.rhyvia.android.forum.ForumScreen
import app.rhyvia.android.forum.ForumViewModel
import app.rhyvia.android.legal.AboutAppMetadata
import app.rhyvia.android.media.MediaUploadCallbacks
import app.rhyvia.android.media.MediaUploadUiState
import app.rhyvia.android.media.MediaUploadViewModel
import app.rhyvia.android.moderation.AbuseReportDialog
import app.rhyvia.android.moderation.ModerationConsoleCallbacks
import app.rhyvia.android.moderation.ModerationViewModel
import app.rhyvia.android.notifications.NotificationsViewModel
import app.rhyvia.android.notifications.ProfileHubCallbacks
import app.rhyvia.android.notifications.ProfileHubState
import app.rhyvia.android.notifications.ProfileHubTab
import app.rhyvia.android.notifications.ProfileNotificationsAndContributionsScreen
import app.rhyvia.android.profile.ProfileAccountCallbacks
import app.rhyvia.android.profile.ProfileAndAccountViewModel
import app.rhyvia.android.venue.VenueDetailSheetState
import app.rhyvia.android.venue.VenueDiscoveryCallbacks
import app.rhyvia.android.venue.VenueDiscoveryScreen
import app.rhyvia.android.venue.VenueDiscoveryViewModel
import app.rhyvia.android.venue.VenuePhotoUploadHost

internal fun mapProfileDeepLinkTab(tab: String?): ProfileHubTab =
    when (tab) {
        "contributions" -> ProfileHubTab.CONTRIBUTIONS
        "security" -> ProfileHubTab.ACCOUNT
        "notifications" -> ProfileHubTab.PREFERENCES
        else -> ProfileHubTab.INBOX
    }

internal fun resolveDeepLinkTarget(link: RhyviaDeepLink): DeepLinkRouteTarget =
    when (link) {
        RhyviaDeepLink.Map -> DeepLinkRouteTarget(destination = TopLevelDestination.MAP)
        is RhyviaDeepLink.VenueDetail ->
            DeepLinkRouteTarget(destination = TopLevelDestination.MAP, venueSlug = link.slug)
        RhyviaDeepLink.Songs -> DeepLinkRouteTarget(destination = TopLevelDestination.SONGS)
        is RhyviaDeepLink.ForumThread ->
            DeepLinkRouteTarget(
                destination = TopLevelDestination.COMMUNITY,
                forumThreadId = link.threadId,
                forumPostId = link.postId,
            )
        is RhyviaDeepLink.Profile ->
            DeepLinkRouteTarget(
                destination = TopLevelDestination.PROFILE,
                profileTab = mapProfileDeepLinkTab(link.tab),
            )
    }

private data class ShellRoutingState(
    val environmentName: String,
    val webOrigin: String,
    val selected: TopLevelDestination,
    val pendingVenueSlug: String?,
    val pendingProfileTab: ProfileHubTab?,
    val authCallbackOutcome: AuthCallbackOutcome,
    val isAuthenticated: Boolean = false,
    val isAuthConfigured: Boolean = false,
    val mapStyles: MapStylesConfig? = null,
)

private data class ShellRoutingCallbacks(
    val onOpenProfile: () -> Unit,
    val onOpenDeepLink: (RhyviaDeepLink) -> Unit,
    val onVenueSlugConsumed: () -> Unit,
    val onProfileTabConsumed: () -> Unit,
    val onDismissAuthCallbackOutcome: () -> Unit,
    val onStartOAuthSignIn: (OAuthProvider) -> Unit = {},
)

/**
 * Material 3 Adaptive navigation shell:
 * - Compact phone -> bottom NavigationBar
 * - Medium / Expanded tablet -> NavigationRail / NavigationDrawer
 * - Wires Map (M3), Games & Songs (M2), Community Forum (M5), Profile/Inbox/Account (M4-M5),
 *   OAuth callbacks, validated deep links, and media upload lifecycle.
 */
@Suppress("LongMethod", "LongParameterList")
@Composable
fun RhyviaAdaptiveShell(
    environmentName: String,
    webOrigin: String,
    lastAuthCallback: AuthCallbackResult,
    modifier: Modifier = Modifier,
    lastAuthCallbackUri: String? = null,
    onAuthCallbackConsumed: () -> Unit = {},
    incomingDeepLink: RhyviaDeepLink? = null,
    onDeepLinkConsumed: () -> Unit = {},
    catalogViewModel: CatalogViewModel = hiltViewModel(),
    forumViewModel: ForumViewModel = hiltViewModel(),
    authShellViewModel: AuthShellViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    var selected by rememberSaveable { mutableStateOf(TopLevelDestination.MAP) }
    var pendingVenueSlug by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingProfileTab by rememberSaveable { mutableStateOf<ProfileHubTab?>(null) }
    val authState by authShellViewModel.authState.collectAsStateWithLifecycle()
    val authCallbackOutcome by authShellViewModel.callbackOutcome.collectAsStateWithLifecycle()
    val launchGateState by authShellViewModel.launchGateState.collectAsStateWithLifecycle()

    val handleDeepLink: (RhyviaDeepLink) -> Unit = { link ->
        val target = resolveDeepLinkTarget(link)
        selected = target.destination
        target.venueSlug?.let { pendingVenueSlug = it }
        target.forumThreadId?.let { tid -> forumViewModel.openThread(tid, target.forumPostId) }
        target.profileTab?.let { pendingProfileTab = it }
    }

    LaunchedEffect(incomingDeepLink) {
        if (incomingDeepLink != null) {
            handleDeepLink(incomingDeepLink)
            onDeepLinkConsumed()
        }
    }

    LaunchedEffect(lastAuthCallback, lastAuthCallbackUri) {
        if (lastAuthCallback != AuthCallbackResult.Ignored) {
            authShellViewModel.handleAuthCallback(lastAuthCallback, lastAuthCallbackUri)
            selected = TopLevelDestination.PROFILE
            pendingProfileTab = ProfileHubTab.ACCOUNT
            onAuthCallbackConsumed()
        }
    }

    val routing =
        ShellRoutingState(
            environmentName = environmentName,
            webOrigin = webOrigin,
            selected = selected,
            pendingVenueSlug = pendingVenueSlug,
            pendingProfileTab = pendingProfileTab,
            authCallbackOutcome = authCallbackOutcome,
            isAuthenticated = authState is AuthState.Authenticated,
            isAuthConfigured = authShellViewModel.isAuthConfigured,
            mapStyles = launchGateState.mapStyles,
        )
    val routingCallbacks =
        ShellRoutingCallbacks(
            onOpenProfile = {
                pendingProfileTab = null
                selected = TopLevelDestination.PROFILE
            },
            onOpenDeepLink = handleDeepLink,
            onVenueSlugConsumed = { pendingVenueSlug = null },
            onProfileTabConsumed = { pendingProfileTab = null },
            onDismissAuthCallbackOutcome = authShellViewModel::dismissCallbackOutcome,
            onStartOAuthSignIn = { provider ->
                authShellViewModel.launchOAuthSignIn(provider) { url ->
                    launchOAuthCustomTab(context, url)
                }
            },
        )

    if (launchGateState.isBlocking) {
        LaunchGateBlockingOverlay(
            state = launchGateState,
            onRetry = authShellViewModel::retryLaunchMetaCheck,
            modifier = modifier,
        )
        return
    }

    RhyviaNavigationFrame(
        selected = selected,
        onSelectDestination = { selected = it },
        modifier = modifier,
    ) { contentModifier ->
        Column(modifier = contentModifier.fillMaxSize()) {
            LaunchGateBanner(
                state = launchGateState,
                onRetry = authShellViewModel::retryLaunchMetaCheck,
                onDismissSoftUpdate = authShellViewModel::dismissSoftUpdateBanner,
            )
            RhyviaDestinationContent(
                routing = routing,
                callbacks = routingCallbacks,
                catalogViewModel = catalogViewModel,
                forumViewModel = forumViewModel,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun RhyviaNavigationFrame(
    selected: TopLevelDestination,
    onSelectDestination: (TopLevelDestination) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Modifier) -> Unit,
) {
    NavigationSuiteScaffold(
        modifier = modifier,
        navigationSuiteItems = {
            TopLevelDestination.entries.forEach { destination ->
                item(
                    selected = selected == destination,
                    onClick = { onSelectDestination(destination) },
                    icon = { Icon(imageVector = destination.icon, contentDescription = null) },
                    label = { Text(destination.label) },
                )
            }
        },
    ) {
        Scaffold(contentWindowInsets = WindowInsets.safeDrawing) { innerPadding ->
            content(Modifier.padding(innerPadding))
        }
    }
}

@Composable
private fun RhyviaDestinationContent(
    routing: ShellRoutingState,
    callbacks: ShellRoutingCallbacks,
    catalogViewModel: CatalogViewModel,
    forumViewModel: ForumViewModel,
    modifier: Modifier = Modifier,
) {
    val catalogState by catalogViewModel.uiState.collectAsStateWithLifecycle()

    when (routing.selected) {
        TopLevelDestination.MAP ->
            VenueDiscoveryRoute(
                games = catalogState.allGames,
                pendingVenueSlug = routing.pendingVenueSlug,
                onPendingVenueSlugConsumed = callbacks.onVenueSlugConsumed,
                launchMapStyles = routing.mapStyles,
                modifier = modifier,
            )
        TopLevelDestination.SONGS ->
            SongsAndGamesRoute(
                catalogViewModel = catalogViewModel,
                modifier = modifier,
            )
        TopLevelDestination.COMMUNITY ->
            ForumRoute(
                onSignIn = if (routing.isAuthenticated) null else callbacks.onOpenProfile,
                forumViewModel = forumViewModel,
                modifier = modifier,
            )
        TopLevelDestination.PROFILE ->
            ProfileHubRoute(
                routing = routing,
                callbacks = callbacks,
                modifier = modifier,
            )
    }
}

@Composable
private fun ForumRoute(
    onSignIn: (() -> Unit)?,
    forumViewModel: ForumViewModel,
    modifier: Modifier = Modifier,
    moderationViewModel: ModerationViewModel = hiltViewModel(),
) {
    val forumState by forumViewModel.uiState.collectAsStateWithLifecycle()
    val modState by moderationViewModel.uiState.collectAsStateWithLifecycle()
    ForumScreen(
        state = forumState,
        onSignIn = onSignIn,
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

@Suppress("LongMethod", "LongParameterList")
@Composable
private fun ProfileHubRoute(
    routing: ShellRoutingState,
    callbacks: ShellRoutingCallbacks,
    modifier: Modifier = Modifier,
    notificationsViewModel: NotificationsViewModel = hiltViewModel(),
    contributionsViewModel: VenueContributionsViewModel = hiltViewModel(),
    profileViewModel: ProfileAndAccountViewModel = hiltViewModel(),
    mediaUploadViewModel: MediaUploadViewModel = hiltViewModel(),
) {
    val moderationViewModel: ModerationViewModel = hiltViewModel()
    val notificationsState by notificationsViewModel.uiState.collectAsStateWithLifecycle()
    val pushState by notificationsViewModel.pushState.collectAsStateWithLifecycle()
    val contributionsState by contributionsViewModel.uiState.collectAsStateWithLifecycle()
    val profileState by profileViewModel.uiState.collectAsStateWithLifecycle()
    val moderationState by moderationViewModel.uiState.collectAsStateWithLifecycle()
    val uploadState by mediaUploadViewModel.uploadState.collectAsStateWithLifecycle()
    val activeTarget by mediaUploadViewModel.activeTarget.collectAsStateWithLifecycle()

    val avatarUploadState =
        if (activeTarget?.purpose == MediaPurpose.AVATAR) {
            uploadState
        } else {
            MediaUploadUiState.Idle
        }

    LaunchedEffect(avatarUploadState) {
        if (avatarUploadState is MediaUploadUiState.Succeeded) {
            profileViewModel.refreshProfile()
        }
    }

    ProfileNotificationsAndContributionsScreen(
        state =
            ProfileHubState(
                notifications = notificationsState,
                push = pushState,
                contributions = contributionsState,
                profile = profileState,
                moderation = moderationState,
                about = buildAboutAppMetadata(routing.environmentName, routing.webOrigin),
                avatarUploadState = avatarUploadState,
                authCallbackOutcome = routing.authCallbackOutcome,
                isAuthenticated = routing.isAuthenticated,
                isAuthConfigured = routing.isAuthConfigured,
            ),
        callbacks =
            ProfileHubCallbacks(
                onRefreshInbox = { unreadOnly -> notificationsViewModel.refresh(unreadOnly) },
                onLoadMoreInbox = notificationsViewModel::loadMore,
                onMarkItemRead = notificationsViewModel::markRead,
                onMarkAllRead = notificationsViewModel::markAllRead,
                onOpenDeepLink = callbacks.onOpenDeepLink,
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
                avatarUploadCallbacks =
                    MediaUploadCallbacks(
                        onSelectPhotoUri = { uri -> mediaUploadViewModel.uploadAvatarFromUri(uri) },
                        onRetryUpload = { mediaUploadViewModel.retryUpload() },
                        onCancelUpload = mediaUploadViewModel::cancelUpload,
                        onDismissStatus = mediaUploadViewModel::dismissUploadStatus,
                    ),
                onDismissAuthCallbackOutcome = callbacks.onDismissAuthCallbackOutcome,
                onStartOAuthSignIn = callbacks.onStartOAuthSignIn,
            ),
        requestedTab = routing.pendingProfileTab,
        onRequestedTabConsumed = callbacks.onProfileTabConsumed,
        modifier = modifier,
    )
}

private fun launchOAuthCustomTab(
    context: Context,
    authorizeUrl: String,
) {
    runCatching {
        CustomTabsIntent.Builder().build().launchUrl(context, Uri.parse(authorizeUrl))
    }
}

private fun buildAboutAppMetadata(
    environmentName: String,
    webOrigin: String,
): AboutAppMetadata =
    AboutAppMetadata(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        environment =
            RhyviaEnvironment(
                name = environmentName,
                webOrigin = webOrigin,
                supabaseUrl = BuildConfig.SUPABASE_URL,
                supabaseAnonKey = BuildConfig.SUPABASE_ANON_KEY,
                oauthCallbackScheme = BuildConfig.OAUTH_CALLBACK_SCHEME,
                supportUrl = BuildConfig.SUPPORT_URL,
                supportEmail = BuildConfig.SUPPORT_EMAIL,
            ),
    )

@Suppress("LongMethod", "LongParameterList")
@Composable
private fun VenueDiscoveryRoute(
    games: List<Game>,
    pendingVenueSlug: String?,
    onPendingVenueSlugConsumed: () -> Unit,
    launchMapStyles: MapStylesConfig?,
    modifier: Modifier = Modifier,
    venueDiscoveryViewModel: VenueDiscoveryViewModel = hiltViewModel(),
    contributionsViewModel: VenueContributionsViewModel = hiltViewModel(),
    mediaUploadViewModel: MediaUploadViewModel = hiltViewModel(),
) {
    val venueState by venueDiscoveryViewModel.uiState.collectAsStateWithLifecycle()
    val contribState by contributionsViewModel.uiState.collectAsStateWithLifecycle()
    val uploadState by mediaUploadViewModel.uploadState.collectAsStateWithLifecycle()
    val activeTarget by mediaUploadViewModel.activeTarget.collectAsStateWithLifecycle()
    var showReportDialog by rememberSaveable { mutableStateOf(false) }
    var showChangeDialog by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(launchMapStyles) {
        if (launchMapStyles != null) {
            venueDiscoveryViewModel.controller.applyMapStyles(launchMapStyles)
        }
    }

    LaunchedEffect(pendingVenueSlug) {
        if (pendingVenueSlug != null) {
            venueDiscoveryViewModel.controller.openVenueDetail(pendingVenueSlug, forceRefresh = false)
            onPendingVenueSlugConsumed()
        }
    }

    val loadedVenue = (venueState.detailSheetState as? VenueDetailSheetState.Loaded)?.detail?.venue
    val venueUploadState =
        if (activeTarget?.purpose == MediaPurpose.VENUE_PHOTO && activeTarget?.entityId == loadedVenue?.id) {
            uploadState
        } else {
            MediaUploadUiState.Idle
        }

    LaunchedEffect(venueUploadState, loadedVenue?.slug) {
        if (venueUploadState is MediaUploadUiState.Succeeded && loadedVenue != null) {
            venueDiscoveryViewModel.controller.openVenueDetail(loadedVenue.slug, forceRefresh = true)
        }
    }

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
        photoUploadHost =
            VenuePhotoUploadHost(
                imageCache = mediaUploadViewModel.imageCache,
                uploadState = venueUploadState,
                onSelectPhotoUri = { venueId, uri ->
                    mediaUploadViewModel.uploadVenuePhotoFromUri(venueId = venueId, uri = uri)
                },
                onRetryUpload = { mediaUploadViewModel.retryUpload() },
                onCancelUpload = mediaUploadViewModel::cancelUpload,
                onDismissStatus = mediaUploadViewModel::dismissUploadStatus,
            ),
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

@Composable
private fun SongsAndGamesRoute(
    catalogViewModel: CatalogViewModel,
    modifier: Modifier = Modifier,
) {
    val catalogState by catalogViewModel.uiState.collectAsStateWithLifecycle()
    var showBrowseGames by rememberSaveable { mutableStateOf(false) }

    if (showBrowseGames) {
        GamesDirectoryScreen(
            searchQuery = catalogState.gameSearchQuery,
            state = catalogState.gamesState,
            onBack = { showBrowseGames = false },
            callbacks =
                GamesDirectoryCallbacks(
                    onSearchQueryChange = catalogViewModel.controller::updateGameSearchQuery,
                    onRefresh = { catalogViewModel.controller.loadGames(forceRefresh = true) },
                    onGameClick = { game ->
                        catalogViewModel.controller.openGameSongs(game.slug)
                        showBrowseGames = false
                    },
                ),
            modifier = modifier,
        )
    } else {
        SongsBrowserScreen(
            state = catalogState,
            callbacks =
                rememberSongsCallbacks(
                    viewModel = catalogViewModel,
                    onBrowseGames = { showBrowseGames = true },
                ),
            modifier = modifier,
        )
    }
}

private fun rememberSongsCallbacks(
    viewModel: CatalogViewModel,
    onBrowseGames: () -> Unit,
): SongsBrowserCallbacks =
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
        onBrowseGames = onBrowseGames,
    )
