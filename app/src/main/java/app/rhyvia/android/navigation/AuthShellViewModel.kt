package app.rhyvia.android.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.BuildConfig
import app.rhyvia.android.core.auth.AuthCallbackOutcome
import app.rhyvia.android.core.auth.AuthCallbackResult
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthState
import app.rhyvia.android.core.network.MetaApiClient
import app.rhyvia.android.core.network.OAuthProvider
import app.rhyvia.android.core.network.RhyviaEnvironment
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Shell-scoped ViewModel restoring encrypted auth sessions on app launch, evaluating the
 * `/api/v1/meta` version/maintenance gate, and routing incoming auth callbacks into
 * [AuthSessionCoordinator].
 */
@HiltViewModel
class AuthShellViewModel
    @Inject
    constructor(
        private val authCoordinator: AuthSessionCoordinator,
        private val environment: RhyviaEnvironment,
        metaApiClient: MetaApiClient,
    ) : ViewModel() {
        private val launchGateController =
            LaunchGateController(
                currentVersionCode = BuildConfig.VERSION_CODE,
                fetchMeta = metaApiClient::fetchMeta,
            )

        val isAuthConfigured: Boolean = environment.isSupabaseConfigured
        val authState: StateFlow<AuthState> = authCoordinator.state
        val callbackOutcome: StateFlow<AuthCallbackOutcome> = authCoordinator.callbackOutcome
        val launchGateState: StateFlow<LaunchGateUiState> = launchGateController.state

        init {
            viewModelScope.launch {
                authCoordinator.restoreSession()
            }
            viewModelScope.launch {
                launchGateController.refresh()
            }
        }

        fun retryLaunchMetaCheck() {
            viewModelScope.launch {
                launchGateController.refresh()
            }
        }

        fun dismissSoftUpdateBanner() {
            launchGateController.dismissSoftUpdate()
        }

        fun launchOAuthSignIn(
            provider: OAuthProvider,
            onAuthorizeUrlReady: (String) -> Unit,
        ) {
            viewModelScope.launch {
                val authorizeUrl = authCoordinator.beginOAuthSignIn(provider) ?: return@launch
                onAuthorizeUrlReady(authorizeUrl)
            }
        }

        fun handleAuthCallback(
            result: AuthCallbackResult,
            rawCallbackUri: String? = null,
        ) {
            if (result == AuthCallbackResult.Ignored) return
            viewModelScope.launch {
                authCoordinator.handleAuthCallback(result = result, rawCallbackUri = rawCallbackUri)
            }
        }

        fun dismissCallbackOutcome() {
            authCoordinator.clearCallbackOutcome()
        }
    }
