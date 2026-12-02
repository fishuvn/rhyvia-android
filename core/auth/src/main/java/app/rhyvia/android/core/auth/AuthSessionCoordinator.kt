package app.rhyvia.android.core.auth

import kotlinx.coroutines.CancellationException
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

sealed interface AuthCallbackOutcome {
    data object Idle : AuthCallbackOutcome

    data object Exchanging : AuthCallbackOutcome

    data class SignedIn(
        val userId: String,
    ) : AuthCallbackOutcome

    data class PasswordRecoveryReady(
        val code: String,
    ) : AuthCallbackOutcome

    data class Failed(
        val errorCode: String,
        val message: String,
    ) : AuthCallbackOutcome
}

interface AuthTokenRefresher {
    suspend fun refresh(refreshToken: String): StoredAuthSession?
}

interface AuthCodeExchanger {
    suspend fun exchangeAuthorizationCode(
        code: String,
        codeVerifier: String,
    ): StoredAuthSession?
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
    private val codeExchanger: AuthCodeExchanger? = null,
) {
    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _callbackOutcome = MutableStateFlow<AuthCallbackOutcome>(AuthCallbackOutcome.Idle)
    val callbackOutcome: StateFlow<AuthCallbackOutcome> = _callbackOutcome.asStateFlow()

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

        val refreshed =
            try {
                refresher.refresh(stored.refreshToken)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }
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

    /**
     * Handles validated OAuth PKCE authorization callbacks, password recovery links, and
     * provider errors without clearing any existing valid session on callback failure.
     */
    suspend fun handleAuthCallback(result: AuthCallbackResult): AuthCallbackOutcome {
        val outcome =
            when (result) {
                AuthCallbackResult.Ignored -> _callbackOutcome.value
                is AuthCallbackResult.Error ->
                    AuthCallbackOutcome.Failed(
                        errorCode = result.errorCode,
                        message =
                            result.description?.trim()?.takeIf { it.isNotEmpty() }
                                ?: "Sign-in was cancelled or failed (${result.errorCode}).",
                    )
                is AuthCallbackResult.PasswordRecovery ->
                    AuthCallbackOutcome.PasswordRecoveryReady(code = result.code)
                is AuthCallbackResult.AuthorizationCode ->
                    exchangePkceAuthorizationCode(code = result.code, state = result.state)
            }
        _callbackOutcome.value = outcome
        return outcome
    }

    fun clearCallbackOutcome() {
        _callbackOutcome.value = AuthCallbackOutcome.Idle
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
        _callbackOutcome.value = AuthCallbackOutcome.Idle
    }

    private suspend fun exchangePkceAuthorizationCode(
        code: String,
        state: String?,
    ): AuthCallbackOutcome {
        val cleanState = state?.trim().orEmpty()
        val verifier =
            if (cleanState.isNotEmpty()) {
                storage.consumePendingPkceVerifier(cleanState)
            } else {
                null
            }
        if (verifier.isNullOrBlank()) {
            return AuthCallbackOutcome.Failed(
                errorCode = "invalid_state",
                message = "Sign-in state expired or did not match. Please start sign-in again.",
            )
        }
        _callbackOutcome.value = AuthCallbackOutcome.Exchanging
        val exchanged =
            try {
                codeExchanger?.exchangeAuthorizationCode(code = code, codeVerifier = verifier)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                null
            }
        return if (exchanged != null) {
            onSessionEstablished(exchanged)
            AuthCallbackOutcome.SignedIn(userId = exchanged.userId)
        } else {
            AuthCallbackOutcome.Failed(
                errorCode = "exchange_failed",
                message = "Could not complete sign-in. Please try again.",
            )
        }
    }
}
