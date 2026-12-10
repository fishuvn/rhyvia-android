package app.rhyvia.android.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthState
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.network.NotificationRemoteDataSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NotificationsViewModel
    @Inject
    constructor(
        remote: NotificationRemoteDataSource,
        private val authCoordinator: AuthSessionCoordinator,
        val pushLifecycleManager: PushTokenLifecycleManager,
    ) : ViewModel() {
        val controller = NotificationsController(remote = remote)
        val uiState: StateFlow<NotificationsUiState> = controller.state
        val pushState: StateFlow<PushLifecycleUiState> = pushLifecycleManager.state

        private var activeSyncJob: Job? = null

        init {
            viewModelScope.launch {
                pushLifecycleManager.refreshPermissionState()
            }
            viewModelScope.launch {
                authCoordinator.state.collect { authState ->
                    activeSyncJob?.cancel()
                    val session = (authState as? AuthState.Authenticated)?.session
                    controller.syncSession(session)
                    if (session != null) {
                        activeSyncJob =
                            viewModelScope.launch {
                                val valid = authCoordinator.ensureValidSession() ?: return@launch
                                pushLifecycleManager.syncTokenForSession(valid)
                                controller.loadInitial(valid)
                                controller.loadPreferences(valid)
                            }
                    }
                }
            }
            viewModelScope.launch {
                pushLifecycleManager.inboxInvalidationEvents.collect {
                    val session = authCoordinator.ensureValidSession()
                    if (session != null) {
                        controller.loadInitial(session)
                    }
                }
            }
        }

        fun refresh(unreadOnly: Boolean = uiState.value.unreadOnlyFilter) {
            viewModelScope.launch {
                controller.loadInitial(authCoordinator.ensureValidSession(), unreadOnly = unreadOnly)
            }
        }

        fun loadMore() {
            viewModelScope.launch {
                controller.loadNextPage(authCoordinator.ensureValidSession())
            }
        }

        fun markRead(notificationId: String) {
            viewModelScope.launch {
                controller.markItemRead(authCoordinator.ensureValidSession(), notificationId)
            }
        }

        fun markAllRead() {
            viewModelScope.launch {
                controller.markAllRead(authCoordinator.ensureValidSession())
            }
        }

        fun updatePreferences(transform: (NotificationPreferences) -> NotificationPreferences) {
            viewModelScope.launch {
                controller.updatePreferences(authCoordinator.ensureValidSession(), transform)
            }
        }

        fun onNotificationPermissionResult(granted: Boolean) {
            viewModelScope.launch {
                pushLifecycleManager.onPermissionResult(
                    granted = granted,
                    session = authCoordinator.ensureValidSession(),
                )
            }
        }
    }
