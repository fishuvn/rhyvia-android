package app.rhyvia.android.auth

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.AbuseReportSubmissionResult
import app.rhyvia.android.core.model.AccountDeletionResult
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ContentFlagStatus
import app.rhyvia.android.core.model.ForumPostModerationResult
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.model.ForumThreadModerationResult
import app.rhyvia.android.core.model.ModerationAuditEntry
import app.rhyvia.android.core.model.ModerationContentFlagItem
import app.rhyvia.android.core.model.ModerationProblemReportItem
import app.rhyvia.android.core.model.ModerationVenueRequestItem
import app.rhyvia.android.core.model.NotificationEventType
import app.rhyvia.android.core.model.NotificationItem
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.model.PushProvider
import app.rhyvia.android.core.model.PushTokenRegistrationRequest
import app.rhyvia.android.core.model.UserProfile
import app.rhyvia.android.core.network.AccountLifecycleRemoteDataSource
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ModerationRemoteDataSource
import app.rhyvia.android.core.network.NotificationRemoteDataSource
import app.rhyvia.android.core.network.ProblemReportModerationUpdate
import app.rhyvia.android.core.network.ProfileRemoteDataSource
import app.rhyvia.android.moderation.ModerationController
import app.rhyvia.android.notifications.NotificationsController
import app.rhyvia.android.profile.ProfileAndAccountController
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SessionLifecycleCompatTest {
    private val userA =
        StoredAuthSession(
            userId = "11111111-1111-4111-8111-111111111111",
            accessToken = "jwt-a",
            refreshToken = "ref-a",
            expiresAtEpochSec = 9_000L,
        )
    private val userB = userA.copy(userId = "22222222-2222-4222-8222-222222222222", accessToken = "jwt-b")
    private val expiredUser = userA.copy(expiresAtEpochSec = 500L)

    @Test
    fun `late notification load returning after sign-out or user switch cannot restore previous user inbox`() =
        runTest {
            val releaseFetch = CompletableDeferred<Unit>()
            val notificationA =
                NotificationItem(
                    id = "notif-a",
                    recipientId = userA.userId,
                    type = NotificationEventType.FORUM_REPLY,
                    title = "User A reply",
                    body = "Private to user A",
                    deepLinkPath = "/profile",
                    readAt = null,
                    createdAt = "2026-12-01T00:00:00Z",
                )
            val controller =
                NotificationsController(
                    remote = DelayedNotificationRemote(releaseFetch = releaseFetch, item = notificationA),
                    clockEpochSec = { 1_000L },
                )

            val loadJob = launch { controller.loadInitial(userA) }
            testScheduler.runCurrent()

            controller.syncSession(null)
            assertThat(controller.state.value.activeUserId).isNull()
            assertThat(controller.state.value.items).isEmpty()

            releaseFetch.complete(Unit)
            loadJob.join()

            assertThat(controller.state.value.activeUserId).isNull()
            assertThat(controller.state.value.items).isEmpty()
        }

    @Test
    fun `late profile load returning after account switch cannot overwrite new user state`() =
        runTest {
            val releaseFetch = CompletableDeferred<Unit>()
            val profileA =
                UserProfile(
                    id = userA.userId,
                    username = "user_a",
                    displayName = "User A",
                    role = "user",
                    isBanned = false,
                    createdAt = "2026-12-01T00:00:00Z",
                    updatedAt = "2026-12-01T00:00:00Z",
                )
            val controller =
                ProfileAndAccountController(
                    profileRemote = DelayedProfileRemote(releaseFetch = releaseFetch, profile = profileA),
                    accountRemote = StubAccountRemote,
                    cache = null,
                    onPerformLocalSignOut = {},
                    clockEpochSec = { 1_000L },
                )

            val loadJob = launch { controller.loadProfile(userA) }
            testScheduler.runCurrent()

            controller.syncSession(userB)
            releaseFetch.complete(Unit)
            loadJob.join()

            assertThat(controller.state.value.activeUserId).isEqualTo(userB.userId)
            assertThat(controller.state.value.profile).isNull()
        }

    @Test
    fun `ModerationController blocks expired sessions and clears queues on unauthenticated response`() =
        runTest {
            val modProfile =
                UserProfile(
                    id = userA.userId,
                    username = "mod_a",
                    displayName = "Mod A",
                    role = "moderator",
                    isBanned = false,
                    createdAt = "2026-12-01T00:00:00Z",
                    updatedAt = "2026-12-01T00:00:00Z",
                )
            val unauthModRemote = UnauthenticatedModerationRemote()
            val controller =
                ModerationController(
                    moderationRemote = unauthModRemote,
                    profileRemote = ImmediateProfileRemote(modProfile),
                    clockEpochSec = { 1_000L },
                )

            val expiredSafety = controller.refreshAuthority(expiredUser)
            assertThat(expiredSafety.canAccessModeration).isFalse()

            controller.loadQueues(userA)
            assertThat(controller.state.value.accountSafety.canAccessModeration).isFalse()
            assertThat(controller.state.value.venueRequests).isEmpty()
            assertThat(controller.state.value.queueError?.code).isEqualTo(CanonicalErrorCode.UNAUTHENTICATED)
        }
}

private class DelayedNotificationRemote(
    private val releaseFetch: CompletableDeferred<Unit>,
    private val item: NotificationItem,
) : NotificationRemoteDataSource {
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
    ): ApiOutcome<List<NotificationItem>> {
        releaseFetch.await()
        return ApiOutcome.Success(listOf(item))
    }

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

private class DelayedProfileRemote(
    private val releaseFetch: CompletableDeferred<Unit>,
    private val profile: UserProfile,
) : ProfileRemoteDataSource {
    override suspend fun fetchMyProfile(
        accessToken: String,
        userId: String,
    ): ApiOutcome<UserProfile> {
        releaseFetch.await()
        return ApiOutcome.Success(profile)
    }

    override suspend fun updateMyProfile(
        accessToken: String,
        userId: String,
        draft: ProfileEditDraft,
    ): ApiOutcome<UserProfile> = ApiOutcome.Success(profile)
}

private class ImmediateProfileRemote(
    private val profile: UserProfile,
) : ProfileRemoteDataSource {
    override suspend fun fetchMyProfile(
        accessToken: String,
        userId: String,
    ): ApiOutcome<UserProfile> = ApiOutcome.Success(profile)

    override suspend fun updateMyProfile(
        accessToken: String,
        userId: String,
        draft: ProfileEditDraft,
    ): ApiOutcome<UserProfile> = ApiOutcome.Success(profile)
}

private object StubAccountRemote : AccountLifecycleRemoteDataSource {
    private val unused = ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Unused", false))

    override suspend fun deleteAccount(
        accessToken: String,
        confirmation: String,
    ): ApiOutcome<AccountDeletionResult> = unused
}

private class UnauthenticatedModerationRemote : ModerationRemoteDataSource {
    private val unauth =
        ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAUTHENTICATED, "Session expired", false))

    override suspend fun submitAbuseReport(
        accessToken: String,
        reporterId: String,
        draft: AbuseReportDraft,
    ): ApiOutcome<AbuseReportSubmissionResult> = unauth

    override suspend fun fetchOpenVenueRequests(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationVenueRequestItem>> = unauth

    override suspend fun approveVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
        markVerified: Boolean,
        forceApply: Boolean,
    ): ApiOutcome<String> = unauth

    override suspend fun rejectVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
    ): ApiOutcome<Unit> = unauth

    override suspend fun fetchOpenProblemReports(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationProblemReportItem>> = unauth

    override suspend fun updateProblemReport(
        accessToken: String,
        update: ProblemReportModerationUpdate,
    ): ApiOutcome<Unit> = unauth

    override suspend fun fetchOpenContentFlags(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationContentFlagItem>> = unauth

    override suspend fun resolveContentFlag(
        accessToken: String,
        flagId: String,
        status: ContentFlagStatus,
        hideTarget: Boolean,
    ): ApiOutcome<Unit> = unauth

    override suspend fun moderateForumThread(
        accessToken: String,
        threadId: String,
        patch: ForumThreadModerationPatch,
    ): ApiOutcome<ForumThreadModerationResult> = unauth

    override suspend fun moderateForumPost(
        accessToken: String,
        postId: String,
        isHidden: Boolean,
    ): ApiOutcome<ForumPostModerationResult> = unauth

    override suspend fun fetchModerationAuditHistory(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationAuditEntry>> = unauth
}
