package app.rhyvia.android.core.auth

import kotlinx.serialization.Serializable

@Serializable
data class StoredAuthSession(
    val userId: String,
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochSec: Long,
    val email: String? = null,
) {
    fun isExpired(
        nowEpochSec: Long,
        skewSeconds: Long = 60L,
    ): Boolean = nowEpochSec + skewSeconds >= expiresAtEpochSec
}

interface SessionStorage {
    suspend fun readSession(): StoredAuthSession?

    suspend fun writeSession(session: StoredAuthSession)

    suspend fun savePendingPkceVerifier(
        state: String,
        codeVerifier: String,
    )

    suspend fun consumePendingPkceVerifier(state: String): String?

    suspend fun clearAll()
}
