package app.rhyvia.android.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthState
import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.database.ForumCacheStore
import app.rhyvia.android.core.model.ProfileEditDraft
import app.rhyvia.android.core.network.AccountLifecycleRemoteDataSource
import app.rhyvia.android.core.network.ProfileRemoteDataSource
import app.rhyvia.android.media.MediaImageCache
import app.rhyvia.android.notifications.PushTokenLifecycleManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ProfileAndAccountViewModel
    @Inject
    constructor(
        profileRemote: ProfileRemoteDataSource,
        accountRemote: AccountLifecycleRemoteDataSource,
        cache: ForumCacheStore,
        private val authCoordinator: AuthSessionCoordinator,
        private val pushLifecycleManager: PushTokenLifecycleManager,
        private val mediaImageCache: MediaImageCache,
    ) : ViewModel() {
        val controller =
            ProfileAndAccountController(
                profileRemote = profileRemote,
                accountRemote = accountRemote,
                cache = cache,
                onPerformLocalSignOut = { session ->
                    pushLifecycleManager.cleanupBeforeSignOut(session)
                    authCoordinator.signOutLocally()
                },
                onClearMediaCaches = mediaImageCache::clearAll,
            )

        val uiState: StateFlow<ProfileAndAccountUiState> = controller.state

        init {
            viewModelScope.launch {
                authCoordinator.state.collect { authState ->
                    val session = (authState as? AuthState.Authenticated)?.session
                    controller.syncSession(session)
                    if (session != null) {
                        controller.loadProfile(session)
                    }
                }
            }
        }

        fun refreshProfile() {
            viewModelScope.launch { controller.loadProfile(currentSession()) }
        }

        fun updateDraft(transform: (ProfileEditDraft) -> ProfileEditDraft) {
            controller.updateDraft(transform)
        }

        fun saveProfile() {
            viewModelScope.launch { controller.saveProfile(currentSession()) }
        }

        fun signOut() {
            viewModelScope.launch { controller.signOut(currentSession()) }
        }

        fun deleteAccount(confirmationText: String) {
            viewModelScope.launch { controller.deleteAccount(currentSession(), confirmationText) }
        }

        private fun currentSession(): StoredAuthSession? =
            (authCoordinator.state.value as? AuthState.Authenticated)?.session
    }
