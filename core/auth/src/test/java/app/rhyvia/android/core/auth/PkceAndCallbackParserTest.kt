package app.rhyvia.android.core.auth

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class PkceAndCallbackParserTest {
    @Test
    fun `generates RFC 7636 S256 PKCE verifier and challenge without padding`() {
        val pair = PkceHelper.generate()
        assertThat(pair.codeVerifier.length).isAtLeast(43)
        assertThat(pair.codeVerifier).doesNotContain("=")
        assertThat(pair.codeChallenge).isEqualTo(PkceHelper.sha256Base64Url(pair.codeVerifier))
        assertThat(pair.codeChallenge).doesNotContain("=")
    }

    @Test
    fun `accepts canonical rhyvia app links and custom callback schemes`() {
        val prod = AuthCallbackParser.parse("https://rhyvia.fishu.io.vn/auth/callback?code=abc123&state=xyz")
        assertThat(prod).isEqualTo(AuthCallbackResult.AuthorizationCode(code = "abc123", state = "xyz"))

        val staging = AuthCallbackParser.parse("https://rhyvia-staging.vercel.app/auth/callback?code=stg1")
        assertThat(staging).isEqualTo(AuthCallbackResult.AuthorizationCode(code = "stg1", state = null))

        val custom = AuthCallbackParser.parse("rhyvia://auth/callback?code=custom1&state=s1")
        assertThat(custom).isEqualTo(AuthCallbackResult.AuthorizationCode(code = "custom1", state = "s1"))

        val recovery = AuthCallbackParser.parse("https://rhyvia.fishu.io.vn/auth/reset-password?code=rec1")
        assertThat(recovery).isEqualTo(AuthCallbackResult.PasswordRecovery(code = "rec1"))
    }

    @Test
    fun `rejects untrusted hosts and phishing schemes`() {
        assertThat(AuthCallbackParser.parse("https://evil.example/auth/callback?code=steal"))
            .isEqualTo(AuthCallbackResult.Ignored)
        assertThat(AuthCallbackParser.parse("https://rhyvia.app/auth/callback?code=legacy"))
            .isEqualTo(AuthCallbackResult.Ignored)
        assertThat(AuthCallbackParser.parse("https://staging.rhyvia.app/auth/callback?code=legacy"))
            .isEqualTo(AuthCallbackResult.Ignored)
        assertThat(AuthCallbackParser.parse("javascript:alert(1)"))
            .isEqualTo(AuthCallbackResult.Ignored)
        assertThat(AuthCallbackParser.parse("http://rhyvia.fishu.io.vn/auth/callback?code=cleartext"))
            .isEqualTo(AuthCallbackResult.Ignored)
    }

    @Test
    fun `surfaces oauth provider error responses`() {
        val err =
            AuthCallbackParser.parse(
                "https://rhyvia.fishu.io.vn/auth/callback?error=access_denied&error_description=User+cancelled",
            )
        assertThat(err).isEqualTo(AuthCallbackResult.Error("access_denied", "User cancelled"))
    }
}

class AuthSessionCoordinatorTest {
    private class FakeStorage : SessionStorage {
        var session: StoredAuthSession? = null
        var pkce: Pair<String, String>? = null
        var cleared = false

        override suspend fun readSession(): StoredAuthSession? = session

        override suspend fun writeSession(session: StoredAuthSession) {
            this.session = session
        }

        override suspend fun savePendingPkceVerifier(
            state: String,
            codeVerifier: String,
        ) {
            pkce = state to codeVerifier
        }

        override suspend fun consumePendingPkceVerifier(state: String): String? {
            val current = pkce
            pkce = null
            return if (current?.first == state) current.second else null
        }

        override suspend fun clearAll() {
            session = null
            pkce = null
            cleared = true
        }
    }

    @Test
    fun `restores guest state when storage is empty and refreshes expired tokens cleanly`() =
        runTest {
            val storage = FakeStorage()
            var wiped = false
            val coordinator =
                AuthSessionCoordinator(
                    storage = storage,
                    refresher =
                        object : AuthTokenRefresher {
                            override suspend fun refresh(refreshToken: String): StoredAuthSession =
                                StoredAuthSession(
                                    userId = "u1",
                                    accessToken = "fresh-access",
                                    refreshToken = "fresh-refresh",
                                    expiresAtEpochSec = 2_000L,
                                )
                        },
                    cacheWiper =
                        object : LocalCacheWiper {
                            override suspend fun wipeAccountScopedCaches() {
                                wiped = true
                            }
                        },
                    clockEpochSec = { 1_000L },
                )

            coordinator.restoreSession()
            assertThat(coordinator.state.value).isEqualTo(AuthState.Guest)

            storage.writeSession(
                StoredAuthSession(
                    userId = "u1",
                    accessToken = "expired",
                    refreshToken = "old-refresh",
                    expiresAtEpochSec = 900L,
                ),
            )
            coordinator.restoreSession()
            val state = coordinator.state.value
            assertThat(state).isInstanceOf(AuthState.Authenticated::class.java)
            assertThat((state as AuthState.Authenticated).session.accessToken).isEqualTo("fresh-access")

            coordinator.signOutLocally()
            assertThat(coordinator.state.value).isEqualTo(AuthState.Guest)
            assertThat(storage.cleared).isTrue()
            assertThat(wiped).isTrue()
        }
}
