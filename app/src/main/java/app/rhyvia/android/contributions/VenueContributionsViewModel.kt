package app.rhyvia.android.contributions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.auth.SessionStorage
import app.rhyvia.android.core.model.ProblemReportDraft
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.network.ContributionRemoteDataSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class VenueContributionsViewModel
    @Inject
    constructor(
        remote: ContributionRemoteDataSource,
        private val sessionStorage: SessionStorage,
    ) : ViewModel() {
        val controller = VenueContributionsController(remote = remote)
        val uiState: StateFlow<VenueContributionsUiState> = controller.state

        fun confirmCabinetWorking(cabinetId: String) {
            viewModelScope.launch {
                controller.confirmCabinetWorking(sessionStorage.readSession(), cabinetId)
            }
        }

        fun startProblemReport(
            venueId: String,
            cabinetId: String? = null,
        ) {
            controller.startProblemReportDraft(venueId = venueId, cabinetId = cabinetId)
        }

        fun updateProblemReport(transform: (ProblemReportDraft) -> ProblemReportDraft) {
            controller.updateProblemReportDraft(transform)
        }

        fun submitProblemReport() {
            viewModelScope.launch {
                controller.submitProblemReport(sessionStorage.readSession())
            }
        }

        fun startVenueChange(draft: VenueChangeRequestDraft) {
            controller.startVenueChangeDraft(draft)
        }

        fun updateVenueChange(transform: (VenueChangeRequestDraft) -> VenueChangeRequestDraft) {
            controller.updateVenueChangeDraft(transform)
        }

        fun submitVenueChange() {
            viewModelScope.launch {
                controller.submitVenueChangeRequest(sessionStorage.readSession())
            }
        }

        fun loadHistory() {
            viewModelScope.launch {
                controller.loadContributionHistory(sessionStorage.readSession())
            }
        }
    }
