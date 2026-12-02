package app.rhyvia.android.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.auth.AuthCallbackOutcome
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Shell-scoped ViewModel restoring encrypted auth sessions on app launch and routing
 * incoming OAuth PKCE and password-recovery callbacks into [AuthSessionCoordinator].
 */
@HiltViewModel
class AuthShellViewModel
    @Inject
    constructor(
        private val authCoordinator: AuthSessionCoordinator,
    ) : ViewModel() {
        val authState: StateFlow<AuthState> = authCoordinator.state
        val callbackOutcome: StateFlow<AuthCallbackOutcome> = authCoordinator.callbackOutcome

        init {
            viewModelScope.launch {
                authCoordinator.restoreSession()
            }
        }

        fun handleAuthCallback(result: AuthCallbackResult) {
            if (result == AuthCallbackResult.Ignored) return
            viewModelScope.launch {
                authCoordinator.handleAuthCallback(result)
            }
        }

        fun dismissCallbackOutcome() {
            authCoordinator.clearCallbackOutcome()
        }
    }
