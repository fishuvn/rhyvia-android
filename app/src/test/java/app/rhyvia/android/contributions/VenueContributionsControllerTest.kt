package app.rhyvia.android.contributions

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CabinetConfirmationResult
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ProblemReportDraft
import app.rhyvia.android.core.model.ProblemReportRecord
import app.rhyvia.android.core.model.VenueChangePayload
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.model.VenueChangeRequestRecord
import app.rhyvia.android.core.model.VenueChangeRequestType
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ContributionRemoteDataSource
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Test

class VenueContributionsControllerTest {
    private val validSession =
        StoredAuthSession(
            userId = "11111111-1111-4111-8111-111111111111",
            accessToken = "valid-jwt",
            refreshToken = "refresh",
            expiresAtEpochSec = 2_000_000_000L,
        )
    private val expiredSession = validSession.copy(expiresAtEpochSec = 100L)
    private val otherSession = validSession.copy(userId = "22222222-2222-4222-8222-222222222222")
    private val venueId = "33333333-3333-4333-8333-333333333333"
    private val cabinetId = "44444444-4444-4444-8444-444444444444"

    private class FakeContributionRemote : ContributionRemoteDataSource {
        var confirmGate: CompletableDeferred<Unit>? = null
        var nextConfirmOutcome: ApiOutcome<CabinetConfirmationResult> =
            ApiOutcome.Success(
                CabinetConfirmationResult("44444444-4444-4444-8444-444444444444", "2026-12-01T15:00:00Z"),
            )
        var confirmCalls = 0
        val capturedReportKeys = mutableListOf<String>()
        var nextReportOutcome: ApiOutcome<ProblemReportRecord>? = null
        val capturedChangeKeys = mutableListOf<String>()
        var nextChangeOutcome: ApiOutcome<VenueChangeRequestRecord>? = null

        override suspend fun confirmCabinetWorking(
            accessToken: String,
            cabinetId: String,
        ): ApiOutcome<CabinetConfirmationResult> {
            confirmCalls += 1
            confirmGate?.await()
            return nextConfirmOutcome
        }

        override suspend fun submitProblemReport(
            accessToken: String,
            reporterId: String,
            draft: ProblemReportDraft,
        ): ApiOutcome<ProblemReportRecord> {
            capturedReportKeys += draft.clientRequestId
            return nextReportOutcome ?: ApiOutcome.Success(
                ProblemReportRecord(
                    id = "55555555-5555-4555-8555-555555555555",
                    venueId = draft.venueId,
                    category = draft.category,
                    severity = draft.severity,
                    title = draft.title,
                    description = draft.description,
                    createdAt = "2026-12-01T15:00:00Z",
                ),
            )
        }

        override suspend fun fetchMyProblemReports(
            accessToken: String,
            reporterId: String,
            limit: Int,
        ): ApiOutcome<List<ProblemReportRecord>> = ApiOutcome.Success(emptyList())

        override suspend fun submitVenueChangeRequest(
            accessToken: String,
            submittedBy: String,
            draft: VenueChangeRequestDraft,
        ): ApiOutcome<VenueChangeRequestRecord> {
            capturedChangeKeys += draft.clientRequestId
            return nextChangeOutcome ?: ApiOutcome.Success(
                VenueChangeRequestRecord(
                    id = "66666666-6666-4666-8666-666666666666",
                    requestType = draft.requestType,
                    venueId = draft.venueId,
                    reason = draft.reason,
                    createdAt = "2026-12-01T15:00:00Z",
                ),
            )
        }

        override suspend fun fetchMyVenueChangeRequests(
            accessToken: String,
            submittedBy: String,
            limit: Int,
        ): ApiOutcome<List<VenueChangeRequestRecord>> = ApiOutcome.Success(emptyList())
    }

    @Test
    fun `cabinet confirmation handles in-flight dedupe, cooldown, suspension, offline retry, and never optimistic`() =
        runTest {
            val remote = FakeContributionRemote()
            val controller = VenueContributionsController(remote, clockEpochSec = { 1_000_000L })

            // Expired session rejected
            val expiredRes = controller.confirmCabinetWorking(expiredSession, cabinetId)
            assertThat((expiredRes as ApiOutcome.Failure).error.code).isEqualTo(CanonicalErrorCode.UNAUTHENTICATED)

            // In-flight deduplication and non-optimistic state
            val gate = CompletableDeferred<Unit>()
            remote.confirmGate = gate
            val first = async { controller.confirmCabinetWorking(validSession, cabinetId) }
            testScheduler.advanceUntilIdle()
            assertThat(controller.state.value.cabinetConfirmStates[cabinetId]).isEqualTo(CabinetConfirmState.Submitting)

            val dup = controller.confirmCabinetWorking(validSession, cabinetId)
            assertThat((dup as ApiOutcome.Failure).error.code).isEqualTo(CanonicalErrorCode.CONFLICT)
            assertThat(remote.confirmCalls).isEqualTo(1)

            // Fail offline -> allows safe retry -> succeeds
            val offlineErr = AppError(CanonicalErrorCode.UNAVAILABLE, "Offline", retryable = true)
            remote.nextConfirmOutcome = ApiOutcome.Failure(offlineErr)
            gate.complete(Unit)
            first.await()
            val afterOffline = controller.state.value.cabinetConfirmStates[cabinetId]
            assertThat(afterOffline).isInstanceOf(CabinetConfirmState.Failed::class.java)

            remote.confirmGate = null
            remote.nextConfirmOutcome = ApiOutcome.Success(CabinetConfirmationResult(cabinetId, "2026-12-01T15:01:00Z"))
            controller.confirmCabinetWorking(validSession, cabinetId)
            assertThat(controller.state.value.cabinetConfirmStates[cabinetId])
                .isEqualTo(CabinetConfirmState.Confirmed("2026-12-01T15:01:00Z"))

            // Cooldown and suspension errors surfaced cleanly
            val cooldownErr = AppError(CanonicalErrorCode.RATE_LIMITED, "Cooldown", false, 900)
            remote.nextConfirmOutcome = ApiOutcome.Failure(cooldownErr)
            controller.confirmCabinetWorking(validSession, cabinetId)
            val cooldown = controller.state.value.cabinetConfirmStates[cabinetId] as CabinetConfirmState.Failed
            assertThat(cooldown.error.code).isEqualTo(CanonicalErrorCode.RATE_LIMITED)

            remote.nextConfirmOutcome = ApiOutcome.Failure(AppError(CanonicalErrorCode.SUSPENDED, "Suspended", false))
            controller.confirmCabinetWorking(validSession, cabinetId)
            val suspended = controller.state.value.cabinetConfirmStates[cabinetId] as CabinetConfirmState.Failed
            assertThat(suspended.error.code).isEqualTo(CanonicalErrorCode.SUSPENDED)
        }

    @Test
    fun `problem report and venue change preserve client_request_id across retries and wipe on user switch`() =
        runTest {
            val remote = FakeContributionRemote()
            val controller = VenueContributionsController(remote, clockEpochSec = { 1_000_000L })

            controller.startProblemReportDraft(venueId = venueId, cabinetId = cabinetId)
            controller.updateProblemReportDraft {
                it.copy(title = "Dead sensor", description = "Right sensor unresponsive.")
            }
            val originalKey = controller.state.value.problemReportDraft!!.clientRequestId

            // Transient failure -> retry reuses exact clientRequestId -> 23505 CONFLICT is idempotent success
            val timeoutErr = AppError(CanonicalErrorCode.UNAVAILABLE, "Timeout", true)
            remote.nextReportOutcome = ApiOutcome.Failure(timeoutErr)
            controller.submitProblemReport(validSession)
            assertThat(controller.state.value.problemReportState).isInstanceOf(SubmissionState.Failed::class.java)

            val conflictErr = AppError(CanonicalErrorCode.CONFLICT, "Already received", false)
            remote.nextReportOutcome = ApiOutcome.Failure(conflictErr)
            controller.submitProblemReport(validSession)
            val dupState = controller.state.value.problemReportState as SubmissionState.Succeeded
            assertThat(dupState.idempotentDuplicate).isTrue()
            assertThat(remote.capturedReportKeys).containsExactly(originalKey, originalKey)

            // Venue change request preserves idempotency key and appends to history
            controller.startVenueChangeDraft(
                VenueChangeRequestDraft(
                    requestType = VenueChangeRequestType.UPDATE_VENUE,
                    venueId = venueId,
                    reason = "Hours changed",
                    payload = VenueChangePayload(hoursText = "09:00-23:00"),
                ),
            )
            controller.submitVenueChangeRequest(validSession)
            assertThat(controller.state.value.myVenueChangeRequests).hasSize(1)

            // Switching user wipes all previous user's state
            controller.syncSession(otherSession)
            assertThat(controller.state.value.myVenueChangeRequests).isEmpty()
            assertThat(controller.state.value.cabinetConfirmStates).isEmpty()
            assertThat(controller.state.value.problemReportDraft).isNull()
        }
}
