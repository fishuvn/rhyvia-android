package app.rhyvia.android.core.testing

import app.rhyvia.android.core.auth.SessionStorage
import app.rhyvia.android.core.auth.StoredAuthSession

class InMemorySessionStorage : SessionStorage {
    private var session: StoredAuthSession? = null
    private var pendingState: String? = null
    private var pendingVerifier: String? = null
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
        pendingState = state
        pendingVerifier = codeVerifier
    }

    override suspend fun consumePendingPkceVerifier(state: String): String? {
        val currentState = pendingState
        val currentVerifier = pendingVerifier
        pendingState = null
        pendingVerifier = null
        return if (currentState == state) currentVerifier else null
    }

    override suspend fun clearAll() {
        session = null
        pendingState = null
        pendingVerifier = null
        clearCount += 1
    }
}
