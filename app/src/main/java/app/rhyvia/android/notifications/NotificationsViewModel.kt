package app.rhyvia.android.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.auth.SessionStorage
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.network.NotificationRemoteDataSource
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class NotificationsViewModel
    @Inject
    constructor(
        remote: NotificationRemoteDataSource,
        private val sessionStorage: SessionStorage,
        val pushLifecycleManager: PushTokenLifecycleManager,
    ) : ViewModel() {
        val controller = NotificationsController(remote = remote)
        val uiState: StateFlow<NotificationsUiState> = controller.state
        val pushState: StateFlow<PushLifecycleUiState> = pushLifecycleManager.state

        init {
            viewModelScope.launch {
                pushLifecycleManager.refreshPermissionState()
                val session = sessionStorage.readSession()
                controller.syncSession(session)
                if (session != null) {
                    pushLifecycleManager.syncTokenForSession(session)
                    controller.loadInitial(session)
                    controller.loadPreferences(session)
                }
            }
            viewModelScope.launch {
                pushLifecycleManager.inboxInvalidationEvents.collect {
                    val session = sessionStorage.readSession()
                    if (session != null) {
                        controller.loadInitial(session)
                    }
                }
            }
        }

        fun refresh(unreadOnly: Boolean = uiState.value.unreadOnlyFilter) {
            viewModelScope.launch {
                controller.loadInitial(sessionStorage.readSession(), unreadOnly = unreadOnly)
            }
        }

        fun loadMore() {
            viewModelScope.launch {
                controller.loadNextPage(sessionStorage.readSession())
            }
        }

        fun markRead(notificationId: String) {
            viewModelScope.launch {
                controller.markItemRead(sessionStorage.readSession(), notificationId)
            }
        }

        fun markAllRead() {
            viewModelScope.launch {
                controller.markAllRead(sessionStorage.readSession())
            }
        }

        fun updatePreferences(transform: (NotificationPreferences) -> NotificationPreferences) {
            viewModelScope.launch {
                controller.updatePreferences(sessionStorage.readSession(), transform)
            }
        }

        fun onNotificationPermissionResult(granted: Boolean) {
            viewModelScope.launch {
                pushLifecycleManager.onPermissionResult(granted = granted, session = sessionStorage.readSession())
            }
        }
    }
