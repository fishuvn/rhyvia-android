package app.rhyvia.android.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthTokenRefresher
import app.rhyvia.android.core.auth.LocalCacheWiper
import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.database.CachedForumListSnapshot
import app.rhyvia.android.core.database.CachedForumThreadSnapshot
import app.rhyvia.android.core.database.ForumCacheStore
import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.AbuseReportSubmissionResult
import app.rhyvia.android.core.model.AccountDeletionResult
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ContentFlagStatus
import app.rhyvia.android.core.model.ForumPostItem
import app.rhyvia.android.core.model.ForumPostModerationResult
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.model.ForumThreadModerationResult
import app.rhyvia.android.core.model.ForumThreadSummary
import app.rhyvia.android.core.model.ModerationAuditEntry
import app.rhyvia.android.core.model.ModerationContentFlagItem
import app.rhyvia.android.core.model.ModerationProblemReportItem
import app.rhyvia.android.core.model.ModerationVenueRequestItem
import app.rhyvia.android.core.model.NotificationItem
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.model.PushEnvironment
import app.rhyvia.android.core.model.PushPermissionStatus
import app.rhyvia.android.core.model.PushProvider
import app.rhyvia.android.core.model.PushTokenRegistrationRequest
import app.rhyvia.android.core.model.UserProfile
import app.rhyvia.android.core.network.AccountLifecycleRemoteDataSource
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ModerationRemoteDataSource
import app.rhyvia.android.core.network.NotificationRemoteDataSource
import app.rhyvia.android.core.network.ProblemReportModerationUpdate
import app.rhyvia.android.core.network.ProfileRemoteDataSource
import app.rhyvia.android.core.testing.InMemorySessionStorage
import app.rhyvia.android.media.MediaImageCache
import app.rhyvia.android.moderation.ModerationViewModel
import app.rhyvia.android.notifications.PersistedPushMetadata
import app.rhyvia.android.notifications.PushClientConfig
import app.rhyvia.android.notifications.PushMetadataStore
import app.rhyvia.android.notifications.PushPermissionInspector
import app.rhyvia.android.notifications.PushTokenLifecycleManager
import app.rhyvia.android.notifications.PushTokenProvider
import app.rhyvia.android.profile.ProfileAndAccountViewModel
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthObserverIsolationTest {
    private val userA =
        StoredAuthSession(
            userId = "11111111-1111-4111-8111-111111111111",
            accessToken = "jwt-a",
            refreshToken = "ref-a",
            expiresAtEpochSec = 4_000_000_000L,
        )
    private val userB = userA.copy(userId = "22222222-2222-4222-8222-222222222222", accessToken = "jwt-b")

    private fun makeProfile(
        userId: String,
        username: String,
        role: String,
    ): UserProfile =
        UserProfile(
            id = userId,
            username = username,
            displayName = username,
            role = role,
            isBanned = false,
            createdAt = "2026-12-01T00:00:00Z",
            updatedAt = "2026-12-01T00:00:00Z",
        )

    private fun makeCoordinator(): AuthSessionCoordinator =
        AuthSessionCoordinator(
            storage = InMemorySessionStorage(),
            refresher =
                object : AuthTokenRefresher {
                    override suspend fun refresh(refreshToken: String): StoredAuthSession? = null
                },
            cacheWiper =
                object : LocalCacheWiper {
                    override suspend fun wipeAccountScopedCaches() = Unit
                },
        )

    @Test
    fun `ProfileAndAccountViewModel clears state promptly on sign-out while profile fetch is suspended`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val vmStore = ViewModelStore()
            try {
                val releaseFetchA = CompletableDeferred<Unit>()
                val coordinator = makeCoordinator()
                val profileA = makeProfile(userA.userId, "user_a", "user")
                val remote =
                    GatedPerUserProfileRemote(
                        gates = mapOf(userA.userId to releaseFetchA),
                        profiles = mapOf(userA.userId to profileA),
                    )
                val viewModel = createProfileViewModel(vmStore, remote, coordinator)

                coordinator.onSessionEstablished(userA)
                testScheduler.runCurrent()
                assertThat(remote.startedUserIds).contains(userA.userId)
                assertThat(viewModel.uiState.value.activeUserId).isEqualTo(userA.userId)

                coordinator.signOut()
                testScheduler.runCurrent()
                assertThat(viewModel.uiState.value.activeUserId).isNull()
                assertThat(viewModel.uiState.value.profile).isNull()

                releaseFetchA.complete(Unit)
                testScheduler.runCurrent()
                assertThat(viewModel.uiState.value.activeUserId).isNull()
                assertThat(viewModel.uiState.value.profile).isNull()
            } finally {
                vmStore.clear()
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `ModerationViewModel clears authority promptly on sign-out and switch while request is suspended`() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            val vmStore = ViewModelStore()
            try {
                val releaseFetchA = CompletableDeferred<Unit>()
                val coordinator = makeCoordinator()
                val modProfileA = makeProfile(userA.userId, "mod_a", "moderator")
                val userProfileB = makeProfile(userB.userId, "user_b", "user")
                val remote =
                    GatedPerUserProfileRemote(
                        gates = mapOf(userA.userId to releaseFetchA),
                        profiles = mapOf(userA.userId to modProfileA, userB.userId to userProfileB),
                    )
                val viewModel = createModerationViewModel(vmStore, remote, coordinator)

                coordinator.onSessionEstablished(userA)
                testScheduler.runCurrent()
                assertThat(remote.startedUserIds).contains(userA.userId)
                assertThat(viewModel.uiState.value.activeUserId).isEqualTo(userA.userId)

                coordinator.onSessionEstablished(userB)
                testScheduler.runCurrent()
                assertThat(viewModel.uiState.value.activeUserId).isEqualTo(userB.userId)
                assertThat(viewModel.uiState.value.accountSafety.canAccessModeration).isFalse()

                releaseFetchA.complete(Unit)
                testScheduler.runCurrent()
                assertThat(viewModel.uiState.value.activeUserId).isEqualTo(userB.userId)
                assertThat(viewModel.uiState.value.accountSafety.canAccessModeration).isFalse()

                coordinator.signOut()
                testScheduler.runCurrent()
                assertThat(viewModel.uiState.value.activeUserId).isNull()
                assertThat(viewModel.uiState.value.accountSafety.canAccessModeration).isFalse()
            } finally {
                vmStore.clear()
                Dispatchers.resetMain()
            }
        }

    private fun createProfileViewModel(
        vmStore: ViewModelStore,
        profileRemote: ProfileRemoteDataSource,
        coordinator: AuthSessionCoordinator,
    ): ProfileAndAccountViewModel {
        val factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ProfileAndAccountViewModel(
                        profileRemote = profileRemote,
                        accountRemote = ObserverStubAccountRemote,
                        cache = ObserverNoOpForumCache,
                        authCoordinator = coordinator,
                        pushLifecycleManager = makePushManager(),
                        mediaImageCache = MediaImageCache(),
                    ) as T
            }
        return ViewModelProvider(vmStore, factory)[ProfileAndAccountViewModel::class.java]
    }

    private fun createModerationViewModel(
        vmStore: ViewModelStore,
        profileRemote: ProfileRemoteDataSource,
        coordinator: AuthSessionCoordinator,
    ): ModerationViewModel {
        val factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    ModerationViewModel(
                        moderationRemote = ObserverStubModerationRemote,
                        profileRemote = profileRemote,
                        authCoordinator = coordinator,
                    ) as T
            }
        return ViewModelProvider(vmStore, factory)[ModerationViewModel::class.java]
    }

    private fun makePushManager(): PushTokenLifecycleManager =
        PushTokenLifecycleManager(
            remote = ObserverStubNotificationRemote,
            tokenProvider =
                object : PushTokenProvider {
                    override fun isConfigured(): Boolean = false

                    override suspend fun currentToken(): String? = null
                },
            permissionInspector =
                object : PushPermissionInspector {
                    override fun currentStatus(): PushPermissionStatus = PushPermissionStatus.UNAVAILABLE
                },
            metadataStore =
                object : PushMetadataStore {
                    private var data = PersistedPushMetadata("install-id")

                    override suspend fun read(): PersistedPushMetadata = data

                    override suspend fun update(
                        transform: (PersistedPushMetadata) -> PersistedPushMetadata,
                    ): PersistedPushMetadata {
                        data = transform(data)
                        return data
                    }
                },
            config = PushClientConfig(appVersionName = "0.1.0", pushEnvironment = PushEnvironment.SANDBOX),
        )
}

private class GatedPerUserProfileRemote(
    private val gates: Map<String, CompletableDeferred<Unit>>,
    private val profiles: Map<String, UserProfile>,
) : ProfileRemoteDataSource {
    val startedUserIds = mutableListOf<String>()

    override suspend fun fetchMyProfile(
        accessToken: String,
        userId: String,
    ): ApiOutcome<UserProfile> {
        startedUserIds += userId
        gates[userId]?.let { gate ->
            withContext(NonCancellable) { gate.await() }
        }
        val profile =
            profiles[userId]
                ?: return ApiOutcome.Failure(AppError(CanonicalErrorCode.NOT_FOUND, "Not found", false))
        return ApiOutcome.Success(profile)
    }

    override suspend fun updateMyProfile(
        accessToken: String,
        userId: String,
        draft: ProfileEditDraft,
    ): ApiOutcome<UserProfile> = fetchMyProfile(accessToken, userId)
}

private object ObserverNoOpForumCache : ForumCacheStore {
    override suspend fun saveThreads(
        threads: List<ForumThreadSummary>,
        fetchedAtEpochMs: Long,
    ) = Unit

    override suspend fun readCachedThreads(
        categoryId: String?,
        searchQuery: String,
        nowEpochMs: Long,
    ): CachedForumListSnapshot = CachedForumListSnapshot(emptyList(), fetchedAtEpochMs = null, isStale = false)

    override suspend fun saveThreadDetail(
        thread: ForumThreadSummary,
        posts: List<ForumPostItem>,
        fetchedAtEpochMs: Long,
    ) = Unit

    override suspend fun readThreadDetail(
        threadId: String,
        nowEpochMs: Long,
    ): CachedForumThreadSnapshot? = null

    override suspend fun saveAccountProfile(
        profile: UserProfile,
        cachedAtEpochMs: Long,
    ) = Unit

    override suspend fun readAccountProfile(userId: String): UserProfile? = null

    override suspend fun clearAccountScopedProfile() = Unit
}

private object ObserverStubAccountRemote : AccountLifecycleRemoteDataSource {
    private val unused = ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Unused", false))

    override suspend fun deleteAccount(
        accessToken: String,
        confirmation: String,
    ): ApiOutcome<AccountDeletionResult> = unused
}

private object ObserverStubNotificationRemote : NotificationRemoteDataSource {
    override suspend fun registerPushToken(
        accessToken: String,
        request: PushTokenRegistrationRequest,
    ): ApiOutcome<String> = ApiOutcome.Success("token-id")

    override suspend fun unregisterPushToken(
        accessToken: String,
        provider: PushProvider,
        token: String,
    ): ApiOutcome<Unit> = ApiOutcome.Success(Unit)

    override suspend fun fetchNotifications(
        accessToken: String,
        limit: Int,
        offset: Int,
        unreadOnly: Boolean,
    ): ApiOutcome<List<NotificationItem>> = ApiOutcome.Success(emptyList())

    override suspend fun markNotificationRead(
        accessToken: String,
        notificationId: String,
        readAtIso: String,
    ): ApiOutcome<Unit> = ApiOutcome.Success(Unit)

    override suspend fun markAllNotificationsRead(accessToken: String): ApiOutcome<Int> = ApiOutcome.Success(0)

    override suspend fun fetchNotificationPreferences(
        accessToken: String,
        userId: String,
    ): ApiOutcome<NotificationPreferences> = ApiOutcome.Success(NotificationPreferences(userId = userId))

    override suspend fun upsertNotificationPreferences(
        accessToken: String,
        preferences: NotificationPreferences,
    ): ApiOutcome<NotificationPreferences> = ApiOutcome.Success(preferences)
}

private object ObserverStubModerationRemote : ModerationRemoteDataSource {
    private val unused = ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Unused", false))

    override suspend fun submitAbuseReport(
        accessToken: String,
        reporterId: String,
        draft: AbuseReportDraft,
    ): ApiOutcome<AbuseReportSubmissionResult> = unused

    override suspend fun fetchOpenVenueRequests(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationVenueRequestItem>> = ApiOutcome.Success(emptyList())

    override suspend fun approveVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
        markVerified: Boolean,
        forceApply: Boolean,
    ): ApiOutcome<String> = unused

    override suspend fun rejectVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
    ): ApiOutcome<Unit> = unused

    override suspend fun fetchOpenProblemReports(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationProblemReportItem>> = ApiOutcome.Success(emptyList())

    override suspend fun updateProblemReport(
        accessToken: String,
        update: ProblemReportModerationUpdate,
    ): ApiOutcome<Unit> = unused

    override suspend fun fetchOpenContentFlags(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationContentFlagItem>> = ApiOutcome.Success(emptyList())

    override suspend fun resolveContentFlag(
        accessToken: String,
        flagId: String,
        status: ContentFlagStatus,
        hideTarget: Boolean,
    ): ApiOutcome<Unit> = unused

    override suspend fun moderateForumThread(
        accessToken: String,
        threadId: String,
        patch: ForumThreadModerationPatch,
    ): ApiOutcome<ForumThreadModerationResult> = unused

    override suspend fun moderateForumPost(
        accessToken: String,
        postId: String,
        isHidden: Boolean,
    ): ApiOutcome<ForumPostModerationResult> = unused

    override suspend fun fetchModerationAuditHistory(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationAuditEntry>> = ApiOutcome.Success(emptyList())
}
