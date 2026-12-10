package app.rhyvia.android.contributions

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CabinetConfirmationResult
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ProblemReportDraft
import app.rhyvia.android.core.model.ProblemReportRecord
import app.rhyvia.android.core.model.UuidValidator
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.model.VenueChangeRequestRecord
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ContributionRemoteDataSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed interface CabinetConfirmState {
    data object Idle : CabinetConfirmState

    data object Submitting : CabinetConfirmState

    data class Confirmed(
        val confirmedAt: String,
    ) : CabinetConfirmState

    data class Failed(
        val error: AppError,
    ) : CabinetConfirmState
}

sealed interface SubmissionState<out T> {
    data object Idle : SubmissionState<Nothing>

    data object Submitting : SubmissionState<Nothing>

    data class Succeeded<T>(
        val record: T?,
        val idempotentDuplicate: Boolean = false,
    ) : SubmissionState<T>

    data class Failed(
        val error: AppError,
    ) : SubmissionState<Nothing>
}

data class VenueContributionsUiState(
    val activeUserId: String? = null,
    val cabinetConfirmStates: Map<String, CabinetConfirmState> = emptyMap(),
    val problemReportDraft: ProblemReportDraft? = null,
    val problemReportState: SubmissionState<ProblemReportRecord> = SubmissionState.Idle,
    val venueChangeDraft: VenueChangeRequestDraft? = null,
    val venueChangeState: SubmissionState<VenueChangeRequestRecord> = SubmissionState.Idle,
    val myProblemReports: List<ProblemReportRecord> = emptyList(),
    val myVenueChangeRequests: List<VenueChangeRequestRecord> = emptyList(),
    val isLoadingHistory: Boolean = false,
    val historyError: AppError? = null,
)

/**
 * Pure coroutine controller for M4 authenticated venue contributions:
 * - Cabinet working confirmation (`rpc/confirm_cabinet_working`, never optimistic before server confirmation)
 * - Problem report submission (`problem_reports` with persisted `client_request_id` UUID idempotency)
 * - Venue change request submission (`venue_change_requests` with persisted `client_request_id` UUID idempotency)
 * - Contribution history tracking & clean user-switch / sign-out reset
 */
class VenueContributionsController(
    private val remote: ContributionRemoteDataSource,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val _state = MutableStateFlow(VenueContributionsUiState())
    val state: StateFlow<VenueContributionsUiState> = _state.asStateFlow()
    private var sessionGeneration: Long = 0L

    fun syncSession(session: StoredAuthSession?) {
        val nextUid = session?.takeIf { !it.isExpired(clockEpochSec()) }?.userId
        val prevUid = _state.value.activeUserId
        when {
            prevUid != null && nextUid != prevUid -> {
                sessionGeneration += 1L
                _state.value = VenueContributionsUiState(activeUserId = nextUid)
            }
            prevUid == null && nextUid != null -> {
                sessionGeneration += 1L
                _state.update { it.copy(activeUserId = nextUid) }
            }
        }
    }

    /**
     * Calls `rpc/confirm_cabinet_working`.
     * - Never claims success optimistically before server confirmation.
     * - Deduplicates concurrent taps for the same cabinet.
     * - Allows safe retry after transient network errors.
     */
    suspend fun confirmCabinetWorking(
        session: StoredAuthSession?,
        cabinetId: String,
    ): ApiOutcome<CabinetConfirmationResult> {
        syncSession(session)
        val valid = requireValidSession(session)
        if (valid == null) {
            val err = AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to confirm cabinet status.", false)
            setCabinetState(cabinetId, CabinetConfirmState.Failed(err))
            return ApiOutcome.Failure(err)
        }
        val currentState = _state.value.cabinetConfirmStates[cabinetId]
        if (currentState is CabinetConfirmState.Submitting) {
            return ApiOutcome.Failure(
                AppError(CanonicalErrorCode.CONFLICT, "Confirmation already in progress.", false),
            )
        }
        setCabinetState(cabinetId, CabinetConfirmState.Submitting)
        return when (val result = remote.confirmCabinetWorking(valid.accessToken, cabinetId)) {
            is ApiOutcome.Success -> {
                setCabinetState(cabinetId, CabinetConfirmState.Confirmed(result.data.confirmedAt))
                result
            }
            is ApiOutcome.Failure -> {
                setCabinetState(cabinetId, CabinetConfirmState.Failed(result.error))
                result
            }
        }
    }

    fun startProblemReportDraft(
        venueId: String,
        cabinetId: String? = null,
    ) {
        _state.update {
            it.copy(
                problemReportDraft =
                    ProblemReportDraft(
                        clientRequestId = UuidValidator.newId(),
                        venueId = venueId,
                        cabinetId = cabinetId,
                    ),
                problemReportState = SubmissionState.Idle,
            )
        }
    }

    fun updateProblemReportDraft(transform: (ProblemReportDraft) -> ProblemReportDraft) {
        _state.update { current ->
            val draft = current.problemReportDraft ?: return@update current
            current.copy(problemReportDraft = transform(draft))
        }
    }

    /**
     * Submits the active problem report draft while preserving its `client_request_id` across retries.
     * A 23505 CONFLICT response indicates the server already persisted this exact idempotent submission.
     */
    suspend fun submitProblemReport(session: StoredAuthSession?): ApiOutcome<ProblemReportRecord?> {
        syncSession(session)
        val draft = _state.value.problemReportDraft
        val valid = requireValidSession(session)
        val preflightError =
            when {
                draft == null -> AppError(CanonicalErrorCode.VALIDATION_ERROR, "No draft active.", false)
                valid == null -> AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to report.", false)
                draft.validate() != null ->
                    AppError(CanonicalErrorCode.VALIDATION_ERROR, draft.validate().orEmpty(), false)
                else -> null
            }
        if (preflightError != null) return failProblemReport(preflightError)
        if (_state.value.problemReportState is SubmissionState.Submitting) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.CONFLICT, "Submission in progress.", false))
        }
        val activeDraft = requireNotNull(draft)
        val activeSession = requireNotNull(valid)
        _state.update { it.copy(problemReportState = SubmissionState.Submitting) }
        val result = remote.submitProblemReport(activeSession.accessToken, activeSession.userId, activeDraft)
        return when (result) {
            is ApiOutcome.Success -> {
                _state.update { state ->
                    val record = result.data
                    val updated = listOf(record) + state.myProblemReports.filterNot { it.id == record.id }
                    state.copy(
                        problemReportState = SubmissionState.Succeeded(record, idempotentDuplicate = false),
                        myProblemReports = updated,
                    )
                }
                ApiOutcome.Success(result.data)
            }
            is ApiOutcome.Failure -> {
                if (result.error.code == CanonicalErrorCode.CONFLICT) {
                    val dup = SubmissionState.Succeeded<ProblemReportRecord>(record = null, idempotentDuplicate = true)
                    _state.update { it.copy(problemReportState = dup) }
                    ApiOutcome.Success(null)
                } else {
                    failProblemReport(result.error)
                }
            }
        }
    }

    fun startVenueChangeDraft(draft: VenueChangeRequestDraft) {
        _state.update {
            it.copy(
                venueChangeDraft = draft,
                venueChangeState = SubmissionState.Idle,
            )
        }
    }

    fun updateVenueChangeDraft(transform: (VenueChangeRequestDraft) -> VenueChangeRequestDraft) {
        _state.update { current ->
            val draft = current.venueChangeDraft ?: return@update current
            current.copy(venueChangeDraft = transform(draft))
        }
    }

    /**
     * Submits the active venue change request while preserving its `client_request_id` across retries.
     */
    suspend fun submitVenueChangeRequest(session: StoredAuthSession?): ApiOutcome<VenueChangeRequestRecord?> {
        syncSession(session)
        val draft = _state.value.venueChangeDraft
        val valid = requireValidSession(session)
        val preflightError =
            when {
                draft == null -> AppError(CanonicalErrorCode.VALIDATION_ERROR, "No draft active.", false)
                valid == null -> AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to edit venues.", false)
                draft.validate() != null ->
                    AppError(CanonicalErrorCode.VALIDATION_ERROR, draft.validate().orEmpty(), false)
                else -> null
            }
        if (preflightError != null) return failVenueChange(preflightError)
        if (_state.value.venueChangeState is SubmissionState.Submitting) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.CONFLICT, "Submission in progress.", false))
        }
        val activeDraft = requireNotNull(draft)
        val activeSession = requireNotNull(valid)
        _state.update { it.copy(venueChangeState = SubmissionState.Submitting) }
        val result = remote.submitVenueChangeRequest(activeSession.accessToken, activeSession.userId, activeDraft)
        return when (result) {
            is ApiOutcome.Success -> {
                _state.update { state ->
                    val record = result.data
                    val updated = listOf(record) + state.myVenueChangeRequests.filterNot { it.id == record.id }
                    state.copy(
                        venueChangeState = SubmissionState.Succeeded(record, idempotentDuplicate = false),
                        myVenueChangeRequests = updated,
                    )
                }
                ApiOutcome.Success(result.data)
            }
            is ApiOutcome.Failure -> {
                if (result.error.code == CanonicalErrorCode.CONFLICT) {
                    val dup =
                        SubmissionState.Succeeded<VenueChangeRequestRecord>(record = null, idempotentDuplicate = true)
                    _state.update { it.copy(venueChangeState = dup) }
                    ApiOutcome.Success(null)
                } else {
                    failVenueChange(result.error)
                }
            }
        }
    }

    suspend fun loadContributionHistory(session: StoredAuthSession?) {
        syncSession(session)
        val valid = requireValidSession(session)
        if (valid == null) {
            val err = AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to view contributions.", false)
            _state.update { it.copy(isLoadingHistory = false, historyError = err) }
            return
        }
        val generation = sessionGeneration
        _state.update { it.copy(isLoadingHistory = true, historyError = null) }
        val reportsRes = remote.fetchMyProblemReports(valid.accessToken, valid.userId)
        val changesRes = remote.fetchMyVenueChangeRequests(valid.accessToken, valid.userId)
        if (sessionGeneration != generation) return
        val reports = (reportsRes as? ApiOutcome.Success)?.data ?: _state.value.myProblemReports
        val changes = (changesRes as? ApiOutcome.Success)?.data ?: _state.value.myVenueChangeRequests
        val firstError = (reportsRes as? ApiOutcome.Failure)?.error ?: (changesRes as? ApiOutcome.Failure)?.error
        _state.update {
            it.copy(
                myProblemReports = reports,
                myVenueChangeRequests = changes,
                isLoadingHistory = false,
                historyError = firstError,
            )
        }
    }

    private fun requireValidSession(session: StoredAuthSession?): StoredAuthSession? =
        session?.takeIf { !it.isExpired(clockEpochSec()) }

    private fun setCabinetState(
        cabinetId: String,
        newState: CabinetConfirmState,
    ) {
        _state.update { state ->
            state.copy(cabinetConfirmStates = state.cabinetConfirmStates + (cabinetId to newState))
        }
    }

    private fun failProblemReport(error: AppError): ApiOutcome.Failure {
        _state.update { it.copy(problemReportState = SubmissionState.Failed(error)) }
        return ApiOutcome.Failure(error)
    }

    private fun failVenueChange(error: AppError): ApiOutcome.Failure {
        _state.update { it.copy(venueChangeState = SubmissionState.Failed(error)) }
        return ApiOutcome.Failure(error)
    }
}
