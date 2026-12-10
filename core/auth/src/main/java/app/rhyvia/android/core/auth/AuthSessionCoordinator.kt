package app.rhyvia.android.core.auth

import app.rhyvia.android.core.network.OAuthProvider
import app.rhyvia.android.core.network.RhyviaEnvironment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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

sealed interface TokenRefreshResult {
    data class Refreshed(
        val session: StoredAuthSession,
    ) : TokenRefreshResult

    data class InvalidSession(
        val errorCode: String,
        val message: String? = null,
    ) : TokenRefreshResult

    data class TransientOrAmbiguousFailure(
        val message: String? = null,
    ) : TokenRefreshResult
}

interface AuthTokenRefresher {
    suspend fun refresh(refreshToken: String): StoredAuthSession?

    suspend fun refreshDetailed(refreshToken: String): TokenRefreshResult {
        val session = refresh(refreshToken)
        return if (session != null) {
            TokenRefreshResult.Refreshed(session)
        } else {
            TokenRefreshResult.TransientOrAmbiguousFailure("Token refresh did not return a session.")
        }
    }
}

interface AuthSessionRevoker {
    suspend fun revokeCurrentSession(accessToken: String): Boolean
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
@Suppress("LongParameterList")
class AuthSessionCoordinator(
    private val storage: SessionStorage,
    private val refresher: AuthTokenRefresher,
    private val cacheWiper: LocalCacheWiper,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val codeExchanger: AuthCodeExchanger? = null,
    private val environment: RhyviaEnvironment? = null,
    private val sessionRevoker: AuthSessionRevoker? = null,
    private val logoutTimeoutMs: Long = DEFAULT_LOGOUT_TIMEOUT_MS,
) {
    private val pkceMutex = Mutex()
    private val refreshMutex = Mutex()
    private var sessionGeneration: Long = 0L
    private var inFlightRefresh: InFlightRefresh? = null
    private val inFlightCodeExchanges = mutableMapOf<String, CompletableDeferred<AuthCallbackOutcome>>()
    private val completedCodeOutcomes = LinkedHashMap<String, AuthCallbackOutcome>()

    private val _state = MutableStateFlow<AuthState>(AuthState.Loading)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    private val _callbackOutcome = MutableStateFlow<AuthCallbackOutcome>(AuthCallbackOutcome.Idle)
    val callbackOutcome: StateFlow<AuthCallbackOutcome> = _callbackOutcome.asStateFlow()

    private val _sessionNotice = MutableStateFlow<String?>(null)
    val sessionNotice: StateFlow<String?> = _sessionNotice.asStateFlow()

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

        val valid = ensureValidSession()
        if (valid == null && _state.value is AuthState.Loading) {
            _state.value = AuthState.Guest
        }
    }

    /**
     * Returns a non-expired [StoredAuthSession], coalescing concurrent refreshes into a single
     * network request. Preserves stored credentials on transient or ambiguous refresh failures
     * without ever returning an expired access token.
     */
    suspend fun ensureValidSession(): StoredAuthSession? =
        when (val plan = prepareRefreshPlan()) {
            RefreshPlan.NoSession -> null
            is RefreshPlan.AlreadyValid -> plan.session
            is RefreshPlan.JoinInFlight -> plan.deferred.await()
            is RefreshPlan.Execute -> runCoalescedRefresh(plan)
        }

    fun clearSessionNotice() {
        _sessionNotice.value = null
    }

    suspend fun beginPkceFlow(): PkcePair {
        val pair = PkceHelper.generate()
        storage.savePendingPkceAttempt(
            PendingPkceAttempt(
                state = pair.state,
                codeVerifier = pair.codeVerifier,
                expiresAtEpochSec = clockEpochSec() + PKCE_TTL_SECONDS,
            ),
        )
        return pair
    }

    /**
     * Generates and persists a fresh PKCE attempt and builds the Supabase Auth OAuth authorize
     * URL for [provider]. Returns `null` when Supabase auth is not configured in this build.
     */
    suspend fun beginOAuthSignIn(provider: OAuthProvider): String? {
        val env = environment ?: return null
        if (!env.isSupabaseConfigured || env.oauthCallbackScheme.isBlank()) return null
        val pair = beginPkceFlow()
        return env.supabaseOAuthAuthorizeUrl(provider = provider, codeChallenge = pair.codeChallenge)
    }

    /**
     * Handles validated OAuth PKCE authorization callbacks, password recovery links, and
     * provider errors without clearing any existing valid session on callback failure.
     */
    suspend fun handleAuthCallback(
        result: AuthCallbackResult,
        rawCallbackUri: String? = null,
    ): AuthCallbackOutcome {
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
                    exchangePkceAuthorizationCode(
                        code = result.code,
                        state = result.state,
                        rawCallbackUri = rawCallbackUri,
                    )
            }
        _callbackOutcome.value = outcome
        return outcome
    }

    fun clearCallbackOutcome() {
        _callbackOutcome.value = AuthCallbackOutcome.Idle
    }

    suspend fun onSessionEstablished(session: StoredAuthSession) {
        val shouldWipeCaches =
            refreshMutex.withLock {
                val previousUserId = (_state.value as? AuthState.Authenticated)?.session?.userId
                sessionGeneration += 1L
                inFlightRefresh = null
                storage.writeSession(session)
                _state.value = AuthState.Authenticated(session)
                _sessionNotice.value = null
                previousUserId != null && previousUserId != session.userId
            }
        if (shouldWipeCaches) {
            cacheWiper.wipeAccountScopedCaches()
        }
    }

    /**
     * Captures the active session, immediately invalidates local credentials and state so
     * observing stores clear synchronously and late refreshes cannot restore the session, then
     * runs bounded current-session-only server cleanup (`POST /auth/v1/logout?scope=local`).
     */
    suspend fun signOut(beforeServerRevoke: (suspend (StoredAuthSession) -> Unit)? = null) {
        val captured = invalidateLocalSession(notice = null)
        if (captured != null) {
            runBoundedCleanup(logoutTimeoutMs) {
                beforeServerRevoke?.invoke(captured)
            }
            runBoundedCleanup(logoutTimeoutMs) {
                sessionRevoker?.revokeCurrentSession(captured.accessToken)
            }
        }
    }

    suspend fun signOutLocally() {
        invalidateLocalSession(notice = null)
    }

    private suspend fun invalidateLocalSession(notice: String?): StoredAuthSession? {
        val captured =
            refreshMutex.withLock {
                val current = (_state.value as? AuthState.Authenticated)?.session ?: storage.readSession()
                sessionGeneration += 1L
                inFlightRefresh = null
                storage.clearAll()
                _state.value = AuthState.Guest
                _callbackOutcome.value = AuthCallbackOutcome.Idle
                _sessionNotice.value = notice
                current
            }
        cacheWiper.wipeAccountScopedCaches()
        return captured
    }

    private suspend fun prepareRefreshPlan(): RefreshPlan =
        refreshMutex.withLock {
            val candidate = (_state.value as? AuthState.Authenticated)?.session ?: storage.readSession()
            val existing = inFlightRefresh
            when {
                candidate == null -> RefreshPlan.NoSession
                !candidate.isExpired(clockEpochSec()) -> {
                    _state.value = AuthState.Authenticated(candidate)
                    RefreshPlan.AlreadyValid(candidate)
                }
                existing != null && existing.generation == sessionGeneration ->
                    RefreshPlan.JoinInFlight(existing.deferred)
                else -> {
                    val deferred = CompletableDeferred<StoredAuthSession?>()
                    val generation = sessionGeneration
                    inFlightRefresh = InFlightRefresh(generation = generation, deferred = deferred)
                    RefreshPlan.Execute(
                        refreshToken = candidate.refreshToken,
                        generation = generation,
                        deferred = deferred,
                    )
                }
            }
        }

    private suspend fun runCoalescedRefresh(plan: RefreshPlan.Execute): StoredAuthSession? {
        val result =
            try {
                refresher.refreshDetailed(plan.refreshToken)
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    refreshMutex.withLock {
                        if (inFlightRefresh?.deferred === plan.deferred) {
                            inFlightRefresh = null
                        }
                    }
                    plan.deferred.complete(null)
                }
                throw ce
            } catch (_: Exception) {
                TokenRefreshResult.TransientOrAmbiguousFailure("Token refresh failed.")
            }
        return finishCoalescedRefresh(plan = plan, result = result)
    }

    private suspend fun finishCoalescedRefresh(
        plan: RefreshPlan.Execute,
        result: TokenRefreshResult,
    ): StoredAuthSession? {
        var shouldWipeCaches = false
        val resolved =
            refreshMutex.withLock {
                if (inFlightRefresh?.deferred === plan.deferred) {
                    inFlightRefresh = null
                }
                if (sessionGeneration != plan.generation) {
                    null
                } else {
                    when (result) {
                        is TokenRefreshResult.Refreshed -> {
                            val persisted = runCatching { storage.writeSession(result.session) }.isSuccess
                            if (persisted) {
                                _state.value = AuthState.Authenticated(result.session)
                                _sessionNotice.value = null
                                result.session
                            } else {
                                null
                            }
                        }
                        is TokenRefreshResult.InvalidSession -> {
                            sessionGeneration += 1L
                            storage.clearAll()
                            _state.value = AuthState.Guest
                            _callbackOutcome.value = AuthCallbackOutcome.Idle
                            _sessionNotice.value = SESSION_EXPIRED_NOTICE
                            shouldWipeCaches = true
                            null
                        }
                        is TokenRefreshResult.TransientOrAmbiguousFailure -> {
                            if (_state.value is AuthState.Loading) {
                                _state.value = AuthState.Guest
                            }
                            null
                        }
                    }
                }
            }
        if (shouldWipeCaches) {
            cacheWiper.wipeAccountScopedCaches()
        }
        plan.deferred.complete(resolved)
        return resolved
    }

    private suspend fun runBoundedCleanup(
        timeoutMs: Long,
        block: suspend () -> Unit,
    ) {
        withTimeoutOrNull(timeoutMs) {
            try {
                block()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                // Best-effort remote cleanup after local session invalidation.
            }
        }
    }

    private suspend fun exchangePkceAuthorizationCode(
        code: String,
        state: String?,
        rawCallbackUri: String?,
    ): AuthCallbackOutcome =
        when (val plan = preparePkceExchange(code = code, state = state, rawCallbackUri = rawCallbackUri)) {
            is PkceExchangePlan.AlreadyCompleted -> plan.outcome
            is PkceExchangePlan.JoinInFlight -> plan.deferred.await()
            is PkceExchangePlan.Rejected -> plan.outcome
            is PkceExchangePlan.Execute -> runPkceExchange(code, plan.codeVerifier, plan.deferred)
        }

    private suspend fun preparePkceExchange(
        code: String,
        state: String?,
        rawCallbackUri: String?,
    ): PkceExchangePlan =
        pkceMutex.withLock {
            completedCodeOutcomes[code]?.let { return@withLock PkceExchangePlan.AlreadyCompleted(it) }
            inFlightCodeExchanges[code]?.let { return@withLock PkceExchangePlan.JoinInFlight(it) }

            val rejection = validateCallbackEnvelope(state = state, rawCallbackUri = rawCallbackUri)
            if (rejection != null) {
                return@withLock PkceExchangePlan.Rejected(rejection)
            }

            val verifier =
                storage.consumePendingPkceAttempt(
                    expectedState = state?.trim(),
                    nowEpochSec = clockEpochSec(),
                )
            if (verifier.isNullOrBlank()) {
                PkceExchangePlan.Rejected(invalidStateOutcome())
            } else {
                val deferred = CompletableDeferred<AuthCallbackOutcome>()
                inFlightCodeExchanges[code] = deferred
                PkceExchangePlan.Execute(codeVerifier = verifier, deferred = deferred)
            }
        }

    private fun validateCallbackEnvelope(
        state: String?,
        rawCallbackUri: String?,
    ): AuthCallbackOutcome.Failed? {
        val env = environment
        val matchesEnv =
            env != null &&
                rawCallbackUri != null &&
                AuthCallbackParser.isExactCallbackForEnvironment(rawCallbackUri, env)
        return when {
            state != null && state.isBlank() -> invalidStateOutcome()
            state == null && !matchesEnv -> invalidCallbackOutcome()
            state != null && env != null && rawCallbackUri != null && !matchesEnv -> invalidCallbackOutcome()
            else -> null
        }
    }

    private suspend fun runPkceExchange(
        code: String,
        codeVerifier: String,
        deferred: CompletableDeferred<AuthCallbackOutcome>,
    ): AuthCallbackOutcome {
        _callbackOutcome.value = AuthCallbackOutcome.Exchanging
        val exchanged =
            try {
                codeExchanger?.exchangeAuthorizationCode(code = code, codeVerifier = codeVerifier)
            } catch (ce: CancellationException) {
                withContext(NonCancellable) {
                    pkceMutex.withLock { inFlightCodeExchanges.remove(code) }
                }
                deferred.cancel(ce)
                throw ce
            } catch (_: Exception) {
                null
            }
        val outcome =
            if (exchanged != null) {
                onSessionEstablished(exchanged)
                AuthCallbackOutcome.SignedIn(userId = exchanged.userId)
            } else {
                AuthCallbackOutcome.Failed(
                    errorCode = "exchange_failed",
                    message = "Could not complete sign-in. Please try again.",
                )
            }
        pkceMutex.withLock {
            inFlightCodeExchanges.remove(code)
            completedCodeOutcomes[code] = outcome
            while (completedCodeOutcomes.size > MAX_RECORDED_AUTH_CODES) {
                val oldestKey = completedCodeOutcomes.keys.firstOrNull() ?: break
                completedCodeOutcomes.remove(oldestKey)
            }
        }
        deferred.complete(outcome)
        return outcome
    }

    private fun invalidStateOutcome(): AuthCallbackOutcome.Failed =
        AuthCallbackOutcome.Failed(
            errorCode = "invalid_state",
            message = "Sign-in state expired or did not match. Please start sign-in again.",
        )

    private fun invalidCallbackOutcome(): AuthCallbackOutcome.Failed =
        AuthCallbackOutcome.Failed(
            errorCode = "invalid_callback",
            message = "Sign-in callback did not match this build environment.",
        )

    private data class InFlightRefresh(
        val generation: Long,
        val deferred: CompletableDeferred<StoredAuthSession?>,
    )

    private sealed interface RefreshPlan {
        data object NoSession : RefreshPlan

        data class AlreadyValid(
            val session: StoredAuthSession,
        ) : RefreshPlan

        data class JoinInFlight(
            val deferred: CompletableDeferred<StoredAuthSession?>,
        ) : RefreshPlan

        data class Execute(
            val refreshToken: String,
            val generation: Long,
            val deferred: CompletableDeferred<StoredAuthSession?>,
        ) : RefreshPlan
    }

    private sealed interface PkceExchangePlan {
        data class AlreadyCompleted(
            val outcome: AuthCallbackOutcome,
        ) : PkceExchangePlan

        data class JoinInFlight(
            val deferred: CompletableDeferred<AuthCallbackOutcome>,
        ) : PkceExchangePlan

        data class Rejected(
            val outcome: AuthCallbackOutcome.Failed,
        ) : PkceExchangePlan

        data class Execute(
            val codeVerifier: String,
            val deferred: CompletableDeferred<AuthCallbackOutcome>,
        ) : PkceExchangePlan
    }

    private companion object {
        const val PKCE_TTL_SECONDS = 600L
        const val MAX_RECORDED_AUTH_CODES = 64
        const val DEFAULT_LOGOUT_TIMEOUT_MS = 5_000L
        const val SESSION_EXPIRED_NOTICE = "Your session expired. Please sign in again."
    }
}
