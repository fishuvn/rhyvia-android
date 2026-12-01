package app.rhyvia.android.moderation

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.AbuseReportSubmissionResult
import app.rhyvia.android.core.model.AbuseReportTargetType
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ContentFlagStatus
import app.rhyvia.android.core.model.ForumPostModerationResult
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.model.ForumThreadModerationResult
import app.rhyvia.android.core.model.ModerationAuditEntry
import app.rhyvia.android.core.model.ModerationAuditSource
import app.rhyvia.android.core.model.ModerationContentFlagItem
import app.rhyvia.android.core.model.ModerationProblemReportItem
import app.rhyvia.android.core.model.ModerationVenueRequestItem
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.model.UserProfile
import app.rhyvia.android.core.model.VenueChangeRequestStatus
import app.rhyvia.android.core.model.VenueChangeRequestType
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ModerationRemoteDataSource
import app.rhyvia.android.core.network.ProblemReportModerationUpdate
import app.rhyvia.android.core.network.ProfileRemoteDataSource
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

private class FakeProfileRemote(
    var profileOutcome: ApiOutcome<UserProfile>,
) : ProfileRemoteDataSource {
    override suspend fun fetchMyProfile(
        accessToken: String,
        userId: String,
    ): ApiOutcome<UserProfile> = profileOutcome

    override suspend fun updateMyProfile(
        accessToken: String,
        userId: String,
        draft: ProfileEditDraft,
    ): ApiOutcome<UserProfile> = profileOutcome
}

private class FakeModerationRemote : ModerationRemoteDataSource {
    var venueRequests: List<ModerationVenueRequestItem> =
        listOf(
            ModerationVenueRequestItem(
                id = "11111111-1111-4111-8111-111111111111",
                requestType = VenueChangeRequestType.UPDATE_VENUE,
                venueId = "22222222-2222-4222-8222-222222222222",
                venueName = "Round1 Shinjuku",
                venueCity = "Tokyo",
                submitterUsername = "player1",
                reason = "Updated hours",
                status = VenueChangeRequestStatus.PENDING,
                reviewNote = null,
                createdAt = "2026-12-01T10:00:00Z",
            ),
        )
    var approveOutcome: ApiOutcome<String> = ApiOutcome.Success("22222222-2222-4222-8222-222222222222")
    var flagSubmitOutcome: ApiOutcome<AbuseReportSubmissionResult> =
        ApiOutcome.Success(AbuseReportSubmissionResult(flagId = "99999999-9999-4999-8999-999999999999"))
    var moderateThreadOutcome: ApiOutcome<ForumThreadModerationResult> =
        ApiOutcome.Success(ForumThreadModerationResult("33333333-3333-4333-8333-333333333333", true, false, false))

    override suspend fun submitAbuseReport(
        accessToken: String,
        reporterId: String,
        draft: AbuseReportDraft,
    ): ApiOutcome<AbuseReportSubmissionResult> = flagSubmitOutcome

    override suspend fun fetchOpenVenueRequests(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationVenueRequestItem>> = ApiOutcome.Success(venueRequests)

    override suspend fun approveVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
        markVerified: Boolean,
        forceApply: Boolean,
    ): ApiOutcome<String> = approveOutcome

    override suspend fun rejectVenueRequest(
        accessToken: String,
        requestId: String,
        reviewNote: String,
    ): ApiOutcome<Unit> = ApiOutcome.Success(Unit)

    override suspend fun fetchOpenProblemReports(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationProblemReportItem>> = ApiOutcome.Success(emptyList())

    override suspend fun updateProblemReport(
        accessToken: String,
        update: ProblemReportModerationUpdate,
    ): ApiOutcome<Unit> = ApiOutcome.Success(Unit)

    override suspend fun fetchOpenContentFlags(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationContentFlagItem>> = ApiOutcome.Success(emptyList())

    override suspend fun resolveContentFlag(
        accessToken: String,
        flagId: String,
        status: ContentFlagStatus,
        hideTarget: Boolean,
    ): ApiOutcome<Unit> = ApiOutcome.Success(Unit)

    override suspend fun moderateForumThread(
        accessToken: String,
        threadId: String,
        patch: ForumThreadModerationPatch,
    ): ApiOutcome<ForumThreadModerationResult> = moderateThreadOutcome

    override suspend fun moderateForumPost(
        accessToken: String,
        postId: String,
        isHidden: Boolean,
    ): ApiOutcome<ForumPostModerationResult> = ApiOutcome.Success(ForumPostModerationResult(postId, isHidden))

    override suspend fun fetchModerationAuditHistory(
        accessToken: String,
        limit: Int,
    ): ApiOutcome<List<ModerationAuditEntry>> =
        ApiOutcome.Success(
            listOf(
                ModerationAuditEntry(
                    id = "rev-1",
                    source = ModerationAuditSource.VENUE_REVISION,
                    actionLabel = "updated",
                    summary = "Verified venue",
                    actorLabel = "@mod",
                    occurredAt = "2026-12-01T12:00:00Z",
                ),
            ),
        )
}

class M6ModerationControllerTest {
    private val modSession =
        StoredAuthSession(
            accessToken = "jwt-mod",
            refreshToken = "ref-mod",
            expiresAtEpochSec = 4_000_000_000L,
            userId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
        )
    private val otherSession =
        StoredAuthSession(
            accessToken = "jwt-user",
            refreshToken = "ref-user",
            expiresAtEpochSec = 4_000_000_000L,
            userId = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
        )

    private fun makeProfile(
        role: String,
        isBanned: Boolean = false,
    ): UserProfile =
        UserProfile(
            id = modSession.userId,
            username = "staff_mod",
            displayName = "Staff Mod",
            role = role,
            isBanned = isBanned,
            createdAt = "2026-11-29T00:00:00Z",
            updatedAt = "2026-12-01T00:00:00Z",
        )

    @Test
    fun `blocks non-moderators and stale offline sessions, and wipes queues on revocation and user switch`() =
        runTest {
            val profileRemote = FakeProfileRemote(ApiOutcome.Success(makeProfile(role = "user")))
            val modRemote = FakeModerationRemote()
            val controller = ModerationController(modRemote, profileRemote)

            // Ordinary user denied moderation access
            controller.loadQueues(modSession)
            assertThat(controller.state.value.accountSafety.canAccessModeration).isFalse()
            assertThat(controller.state.value.venueRequests).isEmpty()

            // Active moderator loads queues & audit history
            profileRemote.profileOutcome = ApiOutcome.Success(makeProfile(role = "moderator"))
            controller.loadQueues(modSession)
            assertThat(controller.state.value.accountSafety.canAccessModeration).isTrue()
            assertThat(controller.state.value.venueRequests).hasSize(1)
            assertThat(controller.state.value.auditEntries).hasSize(1)

            // Offline failure makes authority stale -> drops privileged access and wipes queues
            profileRemote.profileOutcome =
                ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Offline", retryable = true))
            controller.refreshAuthority(modSession)
            assertThat(controller.state.value.accountSafety.isOfflineStale).isTrue()
            assertThat(controller.state.value.accountSafety.canAccessModeration).isFalse()
            assertThat(controller.state.value.venueRequests).isEmpty()

            // Restore mod authority, then receive FORBIDDEN revocation mid-action -> drops privileges & wipes queues
            profileRemote.profileOutcome = ApiOutcome.Success(makeProfile(role = "moderator"))
            controller.loadQueues(modSession)
            modRemote.moderateThreadOutcome =
                ApiOutcome.Failure(AppError(CanonicalErrorCode.FORBIDDEN, "Revoked", false))
            controller.moderateForumThread(
                modSession,
                "33333333-3333-4333-8333-333333333333",
                ForumThreadModerationPatch(isLocked = true),
            )
            assertThat(controller.state.value.accountSafety.canAccessModeration).isFalse()
            assertThat(controller.state.value.venueRequests).isEmpty()
            assertThat(controller.state.value.permissionRevokedBanner).isNotNull()

            // Switching user wipes all prior session state
            controller.syncSession(otherSession)
            assertThat(controller.state.value.activeUserId).isEqualTo(otherSession.userId)
            assertThat(controller.state.value.permissionRevokedBanner).isNull()
        }

    @Test
    fun `handles STALE_REVISION Force Apply conflict, abuse report neutrality, and mid-session suspension`() =
        runTest {
            val profileRemote = FakeProfileRemote(ApiOutcome.Success(makeProfile(role = "moderator")))
            val modRemote = FakeModerationRemote()
            val controller = ModerationController(modRemote, profileRemote)
            controller.loadQueues(modSession)

            // STALE_REVISION triggers explicit Force Apply state
            modRemote.approveOutcome =
                ApiOutcome.Failure(
                    AppError(
                        code = CanonicalErrorCode.CONFLICT,
                        message = "Venue changed since this request was submitted. Review latest state or Force Apply.",
                        retryable = false,
                    ),
                )
            controller.approveVenueRequest(
                session = modSession,
                requestId = "11111111-1111-4111-8111-111111111111",
                reviewNote = "",
                markVerified = false,
                forceApply = false,
            )
            assertThat(controller.state.value.actionState)
                .isInstanceOf(ModerationActionState.StaleRevisionConflict::class.java)

            // Neutral abuse report submission
            controller.startAbuseReport(
                AbuseReportDraft(
                    targetType = AbuseReportTargetType.THREAD,
                    targetId = "33333333-3333-4333-8333-333333333333",
                ),
            )
            controller.submitAbuseReport(modSession)
            val submitted = controller.state.value.abuseReportState as AbuseReportState.Submitted
            assertThat(submitted.message).contains("remains visible")

            // Mid-session suspension disables all writes and clears queues
            modRemote.flagSubmitOutcome =
                ApiOutcome.Failure(AppError(CanonicalErrorCode.SUSPENDED, "Suspended", false))
            controller.startAbuseReport(
                AbuseReportDraft(
                    targetType = AbuseReportTargetType.POST,
                    targetId = "44444444-4444-4444-8444-444444444444",
                ),
            )
            controller.submitAbuseReport(modSession)
            assertThat(controller.state.value.accountSafety.isBanned).isTrue()
            assertThat(controller.state.value.accountSafety.canWriteCommunity).isFalse()
            assertThat(controller.state.value.venueRequests).isEmpty()
        }
}
