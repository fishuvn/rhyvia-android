package app.rhyvia.android.core.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface AuthState {
    data object Loading : AuthState

    data object Guest : AuthState

    data class Authenticated(
        val session: StoredAuthSession,
    ) : AuthState
}

interface AuthTokenRefresher {
    suspend fun refresh(refreshToken: String): StoredAuthSession?
}

interface LocalCacheWiper {
    suspend fun wipeAccountScopedCaches()
}

/**
 * Coordinates guest vs. authenticated session lifecycle without leaking tokens or
 * assuming live Supabase credentials during unit tests.
 */
class AuthSessionCoordinator(
    private val storage: SessionStorage,
    private val refresher: AuthTokenRefresher,
    private val cacheWiper: LocalCacheWiper,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    suspend fun restoreSession() {
        val stored = storage.readSession()
        if (stored == null) {
            _state.value = AuthState.Guest
            return
        }

        if (!stored.isExpired(clockEpochSec())) {
            _state.value = AuthState.Authenticated(stored)
            return
        }

        val refreshed = runCatching { refresher.refresh(stored.refreshToken) }.getOrNull()
        if (refreshed != null) {
            storage.writeSession(refreshed)
            _state.value = AuthState.Authenticated(refreshed)
        } else {
            signOutLocally()
        }
    }

    suspend fun beginPkceFlow(): PkcePair {
        val pair = PkceHelper.generate()
        storage.savePendingPkceVerifier(pair.state, pair.codeVerifier)
        return pair
    }

    suspend fun onSessionEstablished(session: StoredAuthSession) {
        val previousUserId = (_state.value as? AuthState.Authenticated)?.session?.userId
        if (previousUserId != null && previousUserId != session.userId) {
            cacheWiper.wipeAccountScopedCaches()
        }
        storage.writeSession(session)
        _state.value = AuthState.Authenticated(session)
    }

    suspend fun signOutLocally() {
        storage.clearAll()
        cacheWiper.wipeAccountScopedCaches()
        _state.value = AuthState.Guest
    }
}
