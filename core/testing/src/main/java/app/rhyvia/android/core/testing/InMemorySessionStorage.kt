package app.rhyvia.android.core.testing

import app.rhyvia.android.core.auth.PendingPkceAttempt
import app.rhyvia.android.core.auth.SessionStorage
import app.rhyvia.android.core.auth.StoredAuthSession

class InMemorySessionStorage : SessionStorage {
    private var session: StoredAuthSession? = null
    private var pendingAttempt: PendingPkceAttempt? = null
    var clearCount: Int = 0
        private set

    override suspend fun readSession(): StoredAuthSession? = session

    override suspend fun writeSession(session: StoredAuthSession) {
        this.session = session
    }

    override suspend fun savePendingPkceVerifier(
        state: String,
        codeVerifier: String,
    ) {
        pendingAttempt =
            PendingPkceAttempt(
                state = state,
                codeVerifier = codeVerifier,
                expiresAtEpochSec = Long.MAX_VALUE,
            )
    }

    override suspend fun savePendingPkceAttempt(attempt: PendingPkceAttempt) {
        pendingAttempt = attempt
    }

    override suspend fun consumePendingPkceVerifier(state: String): String? =
        consumePendingPkceAttempt(expectedState = state, nowEpochSec = 0L)

    override suspend fun consumePendingPkceAttempt(
        expectedState: String?,
        nowEpochSec: Long,
    ): String? {
        val current = pendingAttempt ?: return null
        return when {
            current.isExpired(nowEpochSec) -> {
                pendingAttempt = null
                null
            }
            expectedState != null && (expectedState.isBlank() || current.state != expectedState) -> null
            else -> {
                pendingAttempt = null
                current.codeVerifier
            }
        }
    }

    override suspend fun clearAll() {
        session = null
        pendingAttempt = null
        clearCount += 1
    }
}
