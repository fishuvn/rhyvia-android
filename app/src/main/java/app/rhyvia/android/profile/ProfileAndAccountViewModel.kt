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
import kotlinx.coroutines.Job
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
                onPerformLocalSignOut = {
                    authCoordinator.signOut(
                        beforeServerRevoke = { captured -> pushLifecycleManager.cleanupBeforeSignOut(captured) },
                    )
                },
                onClearMediaCaches = mediaImageCache::clearAll,
            )

        val uiState: StateFlow<ProfileAndAccountUiState> = controller.state
        private var activeLoadJob: Job? = null

        init {
            viewModelScope.launch {
                authCoordinator.state.collect { authState ->
                    activeLoadJob?.cancel()
                    val session = (authState as? AuthState.Authenticated)?.session
                    controller.syncSession(session)
                    if (session != null) {
                        activeLoadJob =
                            viewModelScope.launch {
                                val valid = authCoordinator.ensureValidSession() ?: return@launch
                                controller.loadProfile(valid)
                            }
                    }
                }
            }
        }

        fun refreshProfile() {
            viewModelScope.launch { controller.loadProfile(authCoordinator.ensureValidSession()) }
        }

        fun updateDraft(transform: (ProfileEditDraft) -> ProfileEditDraft) {
            controller.updateDraft(transform)
        }

        fun saveProfile() {
            viewModelScope.launch { controller.saveProfile(authCoordinator.ensureValidSession()) }
        }

        fun signOut() {
            viewModelScope.launch { controller.signOut(currentSession()) }
        }

        fun deleteAccount(confirmationText: String) {
            viewModelScope.launch { controller.deleteAccount(authCoordinator.ensureValidSession(), confirmationText) }
        }

        private fun currentSession(): StoredAuthSession? =
            (authCoordinator.state.value as? AuthState.Authenticated)?.session
    }
