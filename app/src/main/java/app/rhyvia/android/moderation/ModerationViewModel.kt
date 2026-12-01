package app.rhyvia.android.moderation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthState
import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.ContentFlagStatus
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.ModerationRemoteDataSource
import app.rhyvia.android.core.network.ProblemReportModerationUpdate
import app.rhyvia.android.core.network.ProfileRemoteDataSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ModerationViewModel
    @Inject
    constructor(
        moderationRemote: ModerationRemoteDataSource,
        profileRemote: ProfileRemoteDataSource,
        private val authCoordinator: AuthSessionCoordinator,
    ) : ViewModel() {
        val controller =
            ModerationController(
                moderationRemote = moderationRemote,
                profileRemote = profileRemote,
            )

        val uiState: StateFlow<ModerationUiState> = controller.state

        init {
            viewModelScope.launch {
                authCoordinator.state.collect { authState ->
                    val session = (authState as? AuthState.Authenticated)?.session
                    controller.refreshAuthority(session)
                }
            }
        }

        fun selectTab(tab: ModerationQueueTab) {
            controller.selectTab(tab)
        }

        fun refreshQueues() {
            viewModelScope.launch { controller.loadQueues(currentSession()) }
        }

        fun clearActionBanner() {
            controller.clearActionBanner()
        }

        fun startAbuseReport(draft: AbuseReportDraft) {
            controller.startAbuseReport(draft)
        }

        fun updateAbuseReportDraft(transform: (AbuseReportDraft) -> AbuseReportDraft) {
            controller.updateAbuseReportDraft(transform)
        }

        fun dismissAbuseReport() {
            controller.dismissAbuseReport()
        }

        fun submitAbuseReport() {
            viewModelScope.launch { controller.submitAbuseReport(currentSession()) }
        }

        fun approveVenueRequest(
            requestId: String,
            reviewNote: String,
            markVerified: Boolean,
            forceApply: Boolean,
        ) {
            viewModelScope.launch {
                controller.approveVenueRequest(
                    session = currentSession(),
                    requestId = requestId,
                    reviewNote = reviewNote,
                    markVerified = markVerified,
                    forceApply = forceApply,
                )
            }
        }

        fun rejectVenueRequest(
            requestId: String,
            reviewNote: String,
        ) {
            viewModelScope.launch {
                controller.rejectVenueRequest(currentSession(), requestId, reviewNote)
            }
        }

        fun updateProblemReport(update: ProblemReportModerationUpdate) {
            viewModelScope.launch { controller.updateProblemReport(currentSession(), update) }
        }

        fun resolveContentFlag(
            flagId: String,
            status: ContentFlagStatus,
            hideTarget: Boolean,
        ) {
            viewModelScope.launch {
                controller.resolveContentFlag(currentSession(), flagId, status, hideTarget)
            }
        }

        fun moderateForumThread(
            threadId: String,
            patch: ForumThreadModerationPatch,
            onConfirmed: () -> Unit,
        ) {
            viewModelScope.launch {
                val res = controller.moderateForumThread(currentSession(), threadId, patch)
                if (res is ApiOutcome.Success) onConfirmed()
            }
        }

        fun moderateForumPost(
            postId: String,
            isHidden: Boolean,
            onConfirmed: () -> Unit,
        ) {
            viewModelScope.launch {
                val res = controller.moderateForumPost(currentSession(), postId, isHidden)
                if (res is ApiOutcome.Success) onConfirmed()
            }
        }

        private fun currentSession(): StoredAuthSession? =
            (authCoordinator.state.value as? AuthState.Authenticated)?.session
    }
