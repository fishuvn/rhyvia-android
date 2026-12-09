package app.rhyvia.android.moderation

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.AccountSafetyCapabilities
import app.rhyvia.android.core.model.AccountSafetyEvaluator
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ContentFlagStatus
import app.rhyvia.android.core.model.ForumPostModerationResult
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.model.ForumThreadModerationResult
import app.rhyvia.android.core.model.ModerationAuditEntry
import app.rhyvia.android.core.model.ModerationContentFlagItem
import app.rhyvia.android.core.model.ModerationProblemReportItem
import app.rhyvia.android.core.model.ModerationTransitionValidator
import app.rhyvia.android.core.model.ModerationVenueRequestItem
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ModerationRemoteDataSource
import app.rhyvia.android.core.network.ProblemReportModerationUpdate
import app.rhyvia.android.core.network.ProfileRemoteDataSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class ModerationQueueTab(
    val label: String,
) {
    VENUE_REQUESTS("Venue Queue"),
    PROBLEM_REPORTS("Reports"),
    ABUSE_FLAGS("Abuse Flags"),
    AUDIT_HISTORY("Audit"),
}

sealed interface ModerationActionState {
    data object Idle : ModerationActionState

    data object Working : ModerationActionState

    data class Succeeded(
        val message: String,
    ) : ModerationActionState

    data class StaleRevisionConflict(
        val requestId: String,
        val reviewNote: String,
        val markVerified: Boolean,
        val message: String,
    ) : ModerationActionState

    data class Failed(
        val error: AppError,
    ) : ModerationActionState
}

sealed interface AbuseReportState {
    data object Idle : AbuseReportState

    data object Submitting : AbuseReportState

    data class Submitted(
        val alreadyReported: Boolean,
        val message: String,
    ) : AbuseReportState

    data class Failed(
        val error: AppError,
    ) : AbuseReportState
}

data class ModerationUiState(
    val activeUserId: String? = null,
    val accountSafety: AccountSafetyCapabilities = AccountSafetyCapabilities(),
    val isCheckingAuthority: Boolean = false,
    val activeTab: ModerationQueueTab = ModerationQueueTab.VENUE_REQUESTS,
    val venueRequests: List<ModerationVenueRequestItem> = emptyList(),
    val problemReports: List<ModerationProblemReportItem> = emptyList(),
    val contentFlags: List<ModerationContentFlagItem> = emptyList(),
    val auditEntries: List<ModerationAuditEntry> = emptyList(),
    val isLoadingQueues: Boolean = false,
    val queueError: AppError? = null,
    val inFlightItemIds: Set<String> = emptySet(),
    val actionState: ModerationActionState = ModerationActionState.Idle,
    val abuseReportDraft: AbuseReportDraft? = null,
    val abuseReportState: AbuseReportState = AbuseReportState.Idle,
    val permissionRevokedBanner: String? = null,
)

data class ModerationConsoleCallbacks(
    val onSelectTab: (ModerationQueueTab) -> Unit,
    val onRefresh: () -> Unit,
    val onApproveVenueRequest: (String, String, Boolean, Boolean) -> Unit,
    val onRejectVenueRequest: (String, String) -> Unit,
    val onUpdateProblemReport: (ProblemReportModerationUpdate) -> Unit,
    val onResolveContentFlag: (String, ContentFlagStatus, Boolean) -> Unit,
    val onClearActionBanner: () -> Unit,
)

class ModerationController(
    private val moderationRemote: ModerationRemoteDataSource,
    private val profileRemote: ProfileRemoteDataSource,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val _state = MutableStateFlow(ModerationUiState())
    val state: StateFlow<ModerationUiState> = _state.asStateFlow()
    private var sessionGeneration: Long = 0L

    fun syncSession(session: StoredAuthSession?) {
        val nextUserId = validSession(session)?.userId
        if (_state.value.activeUserId != nextUserId) {
            sessionGeneration += 1L
            // Wipe every account-scoped moderator queue, audit list, and abuse draft on sign-out or switch.
            _state.value = ModerationUiState(activeUserId = nextUserId)
        }
    }

    fun selectTab(tab: ModerationQueueTab) {
        _state.update { it.copy(activeTab = tab) }
    }

    fun clearActionBanner() {
        _state.update { it.copy(actionState = ModerationActionState.Idle) }
    }

    suspend fun refreshAuthority(session: StoredAuthSession?): AccountSafetyCapabilities {
        syncSession(session)
        val valid = validSession(session)
        if (valid == null) {
            val guest = AccountSafetyCapabilities()
            _state.update { it.copy(accountSafety = guest, isCheckingAuthority = false) }
            return guest
        }
        val generation = sessionGeneration
        _state.update { it.copy(isCheckingAuthority = true) }
        val outcome = profileRemote.fetchMyProfile(valid.accessToken, valid.userId)
        if (sessionGeneration != generation) {
            return _state.value.accountSafety
        }
        val safety =
            when (outcome) {
                is ApiOutcome.Success ->
                    AccountSafetyEvaluator.fromProfile(
                        profile = outcome.data,
                        isAuthenticated = true,
                        isOfflineStale = false,
                    )
                is ApiOutcome.Failure -> {
                    val prev = _state.value.accountSafety
                    val banned = outcome.error.code == CanonicalErrorCode.SUSPENDED || prev.isBanned
                    AccountSafetyEvaluator.evaluate(
                        isAuthenticated = outcome.error.code != CanonicalErrorCode.UNAUTHENTICATED,
                        role = prev.role,
                        isBanned = banned,
                        isOfflineStale = true,
                    )
                }
            }
        _state.update { current ->
            val clearQueues = !safety.canAccessModeration
            current.copy(
                accountSafety = safety,
                isCheckingAuthority = false,
                venueRequests = if (clearQueues) emptyList() else current.venueRequests,
                problemReports = if (clearQueues) emptyList() else current.problemReports,
                contentFlags = if (clearQueues) emptyList() else current.contentFlags,
                auditEntries = if (clearQueues) emptyList() else current.auditEntries,
            )
        }
        return safety
    }

    suspend fun loadQueues(session: StoredAuthSession?) {
        val valid = validSession(session)
        val safety = refreshAuthority(valid)
        if (valid == null || !safety.canAccessModeration) {
            val code =
                when {
                    valid == null -> CanonicalErrorCode.UNAUTHENTICATED
                    safety.isBanned -> CanonicalErrorCode.SUSPENDED
                    else -> CanonicalErrorCode.FORBIDDEN
                }
            val message =
                safety.restrictionBanner
                    ?: "Moderator or admin permissions are required to view moderation queues."
            _state.update {
                it.copy(
                    isLoadingQueues = false,
                    queueError = AppError(code, message, retryable = false),
                )
            }
            return
        }
        val generation = sessionGeneration
        _state.update { it.copy(isLoadingQueues = true, queueError = null, permissionRevokedBanner = null) }
        val venuesRes = moderationRemote.fetchOpenVenueRequests(valid.accessToken)
        val reportsRes = moderationRemote.fetchOpenProblemReports(valid.accessToken)
        val flagsRes = moderationRemote.fetchOpenContentFlags(valid.accessToken)
        val auditRes = moderationRemote.fetchModerationAuditHistory(valid.accessToken)
        if (sessionGeneration != generation) return
        val firstFailure =
            listOf(venuesRes, reportsRes, flagsRes, auditRes)
                .filterIsInstance<ApiOutcome.Failure>()
                .firstOrNull()
        if (firstFailure != null) {
            handleAuthorizationFailure(firstFailure.error)
            _state.update { it.copy(isLoadingQueues = false, queueError = firstFailure.error) }
            return
        }
        _state.update {
            it.copy(
                venueRequests = (venuesRes as ApiOutcome.Success).data,
                problemReports = (reportsRes as ApiOutcome.Success).data,
                contentFlags = (flagsRes as ApiOutcome.Success).data,
                auditEntries = (auditRes as ApiOutcome.Success).data,
                isLoadingQueues = false,
                queueError = null,
            )
        }
    }

    fun startAbuseReport(draft: AbuseReportDraft) {
        _state.update {
            it.copy(
                abuseReportDraft = draft,
                abuseReportState = AbuseReportState.Idle,
            )
        }
    }

    fun updateAbuseReportDraft(transform: (AbuseReportDraft) -> AbuseReportDraft) {
        _state.update { current ->
            val draft = current.abuseReportDraft ?: return@update current
            current.copy(abuseReportDraft = transform(draft), abuseReportState = AbuseReportState.Idle)
        }
    }

    fun dismissAbuseReport() {
        _state.update { it.copy(abuseReportDraft = null, abuseReportState = AbuseReportState.Idle) }
    }

    suspend fun submitAbuseReport(session: StoredAuthSession?) {
        val draft = _state.value.abuseReportDraft ?: return
        val lockKey = "flag:${draft.targetType.apiValue}:${draft.targetId}"
        if (lockKey in _state.value.inFlightItemIds) return
        val preflightError =
            when {
                session == null -> AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to submit a report.", false)
                _state.value.accountSafety.isBanned ->
                    AppError(CanonicalErrorCode.SUSPENDED, "Suspended accounts cannot submit reports.", false)
                else -> draft.validate()?.let { AppError(CanonicalErrorCode.VALIDATION_ERROR, it, false) }
            }
        if (preflightError != null) {
            _state.update { it.copy(abuseReportState = AbuseReportState.Failed(preflightError)) }
            return
        }
        val activeSession = session ?: return
        _state.update {
            it.copy(
                inFlightItemIds = it.inFlightItemIds + lockKey,
                abuseReportState = AbuseReportState.Submitting,
            )
        }
        val outcome = moderationRemote.submitAbuseReport(activeSession.accessToken, activeSession.userId, draft)
        _state.update { it.copy(inFlightItemIds = it.inFlightItemIds - lockKey) }
        when (outcome) {
            is ApiOutcome.Success ->
                _state.update {
                    it.copy(
                        abuseReportState =
                            AbuseReportState.Submitted(
                                alreadyReported = outcome.data.alreadyReported,
                                message =
                                    "Report submitted for moderator review. " +
                                        "Content remains visible while moderators review it.",
                            ),
                    )
                }
            is ApiOutcome.Failure -> {
                handleAuthorizationFailure(outcome.error)
                _state.update { it.copy(abuseReportState = AbuseReportState.Failed(outcome.error)) }
            }
        }
    }

    suspend fun approveVenueRequest(
        session: StoredAuthSession?,
        requestId: String,
        reviewNote: String,
        markVerified: Boolean,
        forceApply: Boolean,
    ) {
        if (!acquireModLock(session, requestId)) return
        val outcome =
            moderationRemote.approveVenueRequest(
                accessToken = session!!.accessToken,
                requestId = requestId,
                reviewNote = reviewNote,
                markVerified = markVerified,
                forceApply = forceApply,
            )
        releaseModLock(requestId)
        when (outcome) {
            is ApiOutcome.Success -> {
                _state.update {
                    it.copy(actionState = ModerationActionState.Succeeded("Venue change request approved."))
                }
                loadQueues(session)
            }
            is ApiOutcome.Failure -> {
                handleAuthorizationFailure(outcome.error)
                val nextAction =
                    if (!forceApply && ModerationTransitionValidator.isStaleRevisionConflict(outcome.error)) {
                        ModerationActionState.StaleRevisionConflict(
                            requestId = requestId,
                            reviewNote = reviewNote,
                            markVerified = markVerified,
                            message = outcome.error.message,
                        )
                    } else {
                        ModerationActionState.Failed(outcome.error)
                    }
                _state.update { it.copy(actionState = nextAction) }
            }
        }
    }

    suspend fun rejectVenueRequest(
        session: StoredAuthSession?,
        requestId: String,
        reviewNote: String,
    ) {
        ModerationTransitionValidator.validateVenueRequestTransition("pending", "reject", reviewNote)?.let { msg ->
            val err = AppError(CanonicalErrorCode.VALIDATION_ERROR, msg, false)
            _state.update { it.copy(actionState = ModerationActionState.Failed(err)) }
            return
        }
        if (!acquireModLock(session, requestId)) return
        val outcome = moderationRemote.rejectVenueRequest(session!!.accessToken, requestId, reviewNote)
        releaseModLock(requestId)
        when (outcome) {
            is ApiOutcome.Success -> {
                _state.update {
                    it.copy(actionState = ModerationActionState.Succeeded("Venue change request rejected."))
                }
                loadQueues(session)
            }
            is ApiOutcome.Failure -> {
                handleAuthorizationFailure(outcome.error)
                _state.update { it.copy(actionState = ModerationActionState.Failed(outcome.error)) }
            }
        }
    }

    suspend fun updateProblemReport(
        session: StoredAuthSession?,
        update: ProblemReportModerationUpdate,
    ) {
        if (!acquireModLock(session, update.reportId)) return
        val outcome = moderationRemote.updateProblemReport(session!!.accessToken, update)
        releaseModLock(update.reportId)
        when (outcome) {
            is ApiOutcome.Success -> {
                _state.update {
                    it.copy(
                        actionState =
                            ModerationActionState.Succeeded("Problem report marked ${update.status.label}."),
                    )
                }
                loadQueues(session)
            }
            is ApiOutcome.Failure -> {
                handleAuthorizationFailure(outcome.error)
                _state.update { it.copy(actionState = ModerationActionState.Failed(outcome.error)) }
            }
        }
    }

    suspend fun resolveContentFlag(
        session: StoredAuthSession?,
        flagId: String,
        status: ContentFlagStatus,
        hideTarget: Boolean,
    ) {
        if (!acquireModLock(session, flagId)) return
        val outcome = moderationRemote.resolveContentFlag(session!!.accessToken, flagId, status, hideTarget)
        releaseModLock(flagId)
        when (outcome) {
            is ApiOutcome.Success -> {
                val msg =
                    if (hideTarget) {
                        "Abuse report ${status.label.lowercase()} and target hidden."
                    } else {
                        "Abuse report marked ${status.label.lowercase()}."
                    }
                _state.update { it.copy(actionState = ModerationActionState.Succeeded(msg)) }
                loadQueues(session)
            }
            is ApiOutcome.Failure -> {
                handleAuthorizationFailure(outcome.error)
                _state.update { it.copy(actionState = ModerationActionState.Failed(outcome.error)) }
            }
        }
    }

    suspend fun moderateForumThread(
        session: StoredAuthSession?,
        threadId: String,
        patch: ForumThreadModerationPatch,
    ): ApiOutcome<ForumThreadModerationResult> {
        if (!acquireModLock(session, "thread:$threadId")) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.FORBIDDEN, "Moderation unavailable.", false))
        }
        val outcome = moderationRemote.moderateForumThread(session!!.accessToken, threadId, patch)
        releaseModLock("thread:$threadId")
        when (outcome) {
            is ApiOutcome.Success ->
                _state.update { it.copy(actionState = ModerationActionState.Succeeded("Thread state updated.")) }
            is ApiOutcome.Failure -> {
                handleAuthorizationFailure(outcome.error)
                _state.update { it.copy(actionState = ModerationActionState.Failed(outcome.error)) }
            }
        }
        return outcome
    }

    suspend fun moderateForumPost(
        session: StoredAuthSession?,
        postId: String,
        isHidden: Boolean,
    ): ApiOutcome<ForumPostModerationResult> {
        if (!acquireModLock(session, "post:$postId")) {
            return ApiOutcome.Failure(AppError(CanonicalErrorCode.FORBIDDEN, "Moderation unavailable.", false))
        }
        val outcome = moderationRemote.moderateForumPost(session!!.accessToken, postId, isHidden)
        releaseModLock("post:$postId")
        when (outcome) {
            is ApiOutcome.Success -> {
                val label = if (outcome.data.isHidden) "Reply hidden." else "Reply restored."
                _state.update { it.copy(actionState = ModerationActionState.Succeeded(label)) }
            }
            is ApiOutcome.Failure -> {
                handleAuthorizationFailure(outcome.error)
                _state.update { it.copy(actionState = ModerationActionState.Failed(outcome.error)) }
            }
        }
        return outcome
    }

    private fun acquireModLock(
        session: StoredAuthSession?,
        itemKey: String,
    ): Boolean {
        val current = _state.value
        if (itemKey in current.inFlightItemIds) return false
        if (session == null || !current.accountSafety.canAccessModeration) {
            val code =
                if (current.accountSafety.isBanned) CanonicalErrorCode.SUSPENDED else CanonicalErrorCode.FORBIDDEN
            val err = AppError(code, "Moderator permissions are required.", false)
            _state.update { it.copy(actionState = ModerationActionState.Failed(err)) }
            return false
        }
        _state.update {
            it.copy(
                inFlightItemIds = it.inFlightItemIds + itemKey,
                actionState = ModerationActionState.Working,
            )
        }
        return true
    }

    private fun releaseModLock(itemKey: String) {
        _state.update { it.copy(inFlightItemIds = it.inFlightItemIds - itemKey) }
    }

    private fun handleAuthorizationFailure(error: AppError) {
        when (error.code) {
            CanonicalErrorCode.SUSPENDED -> {
                val revoked =
                    AccountSafetyEvaluator.evaluate(
                        isAuthenticated = true,
                        role = _state.value.accountSafety.role,
                        isBanned = true,
                        isOfflineStale = false,
                    )
                _state.update {
                    it.copy(
                        accountSafety = revoked,
                        venueRequests = emptyList(),
                        problemReports = emptyList(),
                        contentFlags = emptyList(),
                        auditEntries = emptyList(),
                        permissionRevokedBanner = revoked.restrictionBanner,
                    )
                }
            }
            CanonicalErrorCode.FORBIDDEN -> {
                if (_state.value.accountSafety.canAccessModeration) {
                    val downgraded =
                        AccountSafetyEvaluator.evaluate(
                            isAuthenticated = true,
                            role = "user",
                            isBanned = false,
                            isOfflineStale = false,
                        )
                    _state.update {
                        it.copy(
                            accountSafety = downgraded,
                            venueRequests = emptyList(),
                            problemReports = emptyList(),
                            contentFlags = emptyList(),
                            auditEntries = emptyList(),
                            permissionRevokedBanner =
                                "Moderator permissions were revoked or expired. Moderation queues cleared.",
                        )
                    }
                }
            }
            CanonicalErrorCode.UNAUTHENTICATED -> {
                val guest = AccountSafetyCapabilities()
                _state.update {
                    it.copy(
                        accountSafety = guest,
                        venueRequests = emptyList(),
                        problemReports = emptyList(),
                        contentFlags = emptyList(),
                        auditEntries = emptyList(),
                        permissionRevokedBanner = "Your session expired. Sign in again to continue.",
                    )
                }
            }
            else -> Unit
        }
    }

    private fun validSession(session: StoredAuthSession?): StoredAuthSession? =
        session?.takeIf { !it.isExpired(clockEpochSec()) }
}
