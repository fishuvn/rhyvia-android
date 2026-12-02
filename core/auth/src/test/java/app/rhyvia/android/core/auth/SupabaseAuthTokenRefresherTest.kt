package app.rhyvia.android.core.auth

import app.rhyvia.android.core.network.RhyviaEnvironment
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.IOException

class SupabaseAuthTokenRefresherTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val configuredEnv =
        RhyviaEnvironment(
            name = "staging",
            webOrigin = "https://rhyvia-staging.vercel.app",
            supabaseUrl = "https://dfngybicrsbgbdwcefin.supabase.co",
            supabaseAnonKey = "public-anon-key-only",
            oauthCallbackScheme = "rhyvia-staging",
        )
    private val unconfiguredEnv =
        RhyviaEnvironment(
            name = "dev",
            webOrigin = "http://10.0.2.2:3000",
            supabaseUrl = "",
            supabaseAnonKey = "",
            oauthCallbackScheme = "rhyvia-dev",
        )

    private class InMemoryTestStorage : SessionStorage {
        var session: StoredAuthSession? = null
        val pkceVerifiers = mutableMapOf<String, String>()
        var cleared = false

        override suspend fun readSession(): StoredAuthSession? = session

        override suspend fun writeSession(session: StoredAuthSession) {
            this.session = session
        }

        override suspend fun savePendingPkceVerifier(
            state: String,
            codeVerifier: String,
        ) {
            pkceVerifiers[state] = codeVerifier
        }

        override suspend fun consumePendingPkceVerifier(state: String): String? = pkceVerifiers.remove(state)

        override suspend fun clearAll() {
            session = null
            pkceVerifiers.clear()
            cleared = true
        }
    }

    private fun buildCoordinator(
        storage: SessionStorage,
        refresher: SupabaseAuthTokenRefresher,
        onWipe: () -> Unit = {},
        clockEpochSec: () -> Long = { 2_000L },
    ): AuthSessionCoordinator =
        AuthSessionCoordinator(
            storage = storage,
            refresher = refresher,
            codeExchanger = refresher,
            cacheWiper =
                object : LocalCacheWiper {
                    override suspend fun wipeAccountScopedCaches() = onWipe()
                },
            clockEpochSec = clockEpochSec,
        )

    @Test
    fun `refreshes expired token via Supabase Auth REST and persists rotated tokens`() =
        runTest {
            var capturedBody = ""
            var capturedApiKey: String? = null
            var capturedAuthHeader: String? = "unset"
            var capturedGrantType: String? = null
            val engine =
                MockEngine { request ->
                    assertThat(request.method).isEqualTo(HttpMethod.Post)
                    assertThat(request.url.encodedPath).isEqualTo("/auth/v1/token")
                    capturedGrantType = request.url.parameters["grant_type"]
                    capturedApiKey = request.headers["apikey"]
                    capturedAuthHeader = request.headers[HttpHeaders.Authorization]
                    capturedBody = (request.body as TextContent).text
                    respond(ROTATED_SESSION_JSON, HttpStatusCode.OK, jsonHeaders)
                }

            val refresher = SupabaseAuthTokenRefresher(HttpClient(engine), configuredEnv, json) { 2_000L }
            val storage =
                InMemoryTestStorage().apply {
                    session = StoredAuthSession(TEST_USER_ID, "expired-jwt", "old-refresh-token", 1_500L)
                }
            val coordinator = buildCoordinator(storage = storage, refresher = refresher)

            coordinator.restoreSession()

            assertThat(capturedGrantType).isEqualTo("refresh_token")
            assertThat(capturedApiKey).isEqualTo("public-anon-key-only")
            assertThat(capturedAuthHeader).isNull()
            val bodyJson = json.parseToJsonElement(capturedBody).jsonObject
            assertThat(bodyJson["refresh_token"]?.jsonPrimitive?.content).isEqualTo("old-refresh-token")

            val authenticated = coordinator.state.value as AuthState.Authenticated
            assertThat(authenticated.session.accessToken).isEqualTo("new-access-jwt")
            assertThat(authenticated.session.refreshToken).isEqualTo("rotated-refresh-token")
            assertThat(authenticated.session.expiresAtEpochSec).isEqualTo(5_000L)
            assertThat(authenticated.session.email).isEqualTo("player@rhyvia.app")
            assertThat(storage.session).isEqualTo(authenticated.session)
        }

    @Test
    fun `falls back to clock plus expires_in when expires_at is absent`() =
        runTest {
            val engine = MockEngine { respond(EXPIRES_IN_ONLY_JSON, HttpStatusCode.OK, jsonHeaders) }
            val refresher = SupabaseAuthTokenRefresher(HttpClient(engine), configuredEnv, json) { 10_000L }

            val refreshed = refresher.refresh("old-refresh")
            assertThat(refreshed).isNotNull()
            assertThat(refreshed?.expiresAtEpochSec).isEqualTo(11_800L)
        }

    @Test
    fun `returns null on HTTP 400 and 401 so coordinator signs out locally`() =
        runTest {
            for (status in listOf(HttpStatusCode.BadRequest, HttpStatusCode.Unauthorized)) {
                val engine =
                    MockEngine {
                        respond(
                            content = """{"error":"invalid_grant","error_description":"Invalid Refresh Token"}""",
                            status = status,
                            headers = jsonHeaders,
                        )
                    }
                val refresher = SupabaseAuthTokenRefresher(HttpClient(engine), configuredEnv, json)
                val storage =
                    InMemoryTestStorage().apply {
                        session = StoredAuthSession("u-1", "expired", "revoked-token", 100L)
                    }
                var wiped = false
                val coordinator = buildCoordinator(storage, refresher, onWipe = { wiped = true }) { 1_000L }

                coordinator.restoreSession()

                assertThat(coordinator.state.value).isEqualTo(AuthState.Guest)
                assertThat(storage.cleared).isTrue()
                assertThat(wiped).isTrue()
            }
        }

    @Test
    fun `handles unconfigured environment, network errors, and malformed payloads safely`() =
        runTest {
            var networkCalls = 0
            val countingEngine =
                MockEngine {
                    networkCalls++
                    respond("", HttpStatusCode.OK)
                }
            val unconfiguredRefresher = SupabaseAuthTokenRefresher(HttpClient(countingEngine), unconfiguredEnv, json)
            assertThat(unconfiguredRefresher.refresh("any-token")).isNull()
            assertThat(unconfiguredRefresher.exchangeAuthorizationCode("code", "verifier")).isNull()
            assertThat(networkCalls).isEqualTo(0)

            val ioFailureEngine = MockEngine { throw IOException("offline") }
            val offlineRefresher = SupabaseAuthTokenRefresher(HttpClient(ioFailureEngine), configuredEnv, json)
            assertThat(offlineRefresher.refresh("any-token")).isNull()

            val badJsonEngine = MockEngine { respond("not-json", HttpStatusCode.OK, jsonHeaders) }
            val badJsonRefresher = SupabaseAuthTokenRefresher(HttpClient(badJsonEngine), configuredEnv, json)
            assertThat(badJsonRefresher.refresh("any-token")).isNull()
        }

    @Test
    fun `exchanges valid PKCE callback and rejects mismatched state`() =
        runTest {
            var capturedPkceBody = ""
            val engine =
                MockEngine { request ->
                    assertThat(request.url.parameters["grant_type"]).isEqualTo("pkce")
                    assertThat(request.headers["apikey"]).isEqualTo("public-anon-key-only")
                    capturedPkceBody = (request.body as TextContent).text
                    respond(PKCE_SESSION_JSON, HttpStatusCode.OK, jsonHeaders)
                }
            val refresher = SupabaseAuthTokenRefresher(HttpClient(engine), configuredEnv, json)
            val coordinator = buildCoordinator(InMemoryTestStorage(), refresher) { 1_000L }

            val pair = coordinator.beginPkceFlow()
            val badState =
                coordinator.handleAuthCallback(
                    AuthCallbackResult.AuthorizationCode(code = "auth-code-1", state = "wrong-state"),
                )
            assertThat((badState as AuthCallbackOutcome.Failed).errorCode).isEqualTo("invalid_state")

            val okOutcome =
                coordinator.handleAuthCallback(
                    AuthCallbackResult.AuthorizationCode(code = "auth-code-1", state = pair.state),
                )
            assertThat(okOutcome).isEqualTo(AuthCallbackOutcome.SignedIn("user-pkce"))
            val bodyJson = json.parseToJsonElement(capturedPkceBody).jsonObject
            assertThat(bodyJson["auth_code"]?.jsonPrimitive?.content).isEqualTo("auth-code-1")
            assertThat(bodyJson["code_verifier"]?.jsonPrimitive?.content).isEqualTo(pair.codeVerifier)
            assertThat((coordinator.state.value as AuthState.Authenticated).session.userId).isEqualTo("user-pkce")
        }

    @Test
    fun `preserves existing session on OAuth error and records password recovery code`() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val refresher = SupabaseAuthTokenRefresher(HttpClient(engine), configuredEnv, json)
            val coordinator = buildCoordinator(InMemoryTestStorage(), refresher) { 1_000L }
            coordinator.onSessionEstablished(StoredAuthSession("user-1", "tok", "ref", 9_000L))

            val errOutcome =
                coordinator.handleAuthCallback(
                    AuthCallbackResult.Error(errorCode = "access_denied", description = "Cancelled"),
                )
            assertThat(errOutcome).isEqualTo(AuthCallbackOutcome.Failed("access_denied", "Cancelled"))
            assertThat(coordinator.state.value).isInstanceOf(AuthState.Authenticated::class.java)

            val recoveryOutcome =
                coordinator.handleAuthCallback(AuthCallbackResult.PasswordRecovery(code = "rec-code-42"))
            assertThat(recoveryOutcome).isEqualTo(AuthCallbackOutcome.PasswordRecoveryReady("rec-code-42"))
        }

    @Test
    fun `rethrows CancellationException during token refresh`() =
        runTest {
            val engine = MockEngine { suspendCancellableCoroutine<Nothing> { _ -> } }
            val refresher = SupabaseAuthTokenRefresher(HttpClient(engine), configuredEnv, json)
            var cancelled = false
            val job =
                launch {
                    try {
                        refresher.refresh("token")
                    } catch (ce: CancellationException) {
                        cancelled = true
                        throw ce
                    }
                }
            testScheduler.runCurrent()
            job.cancel("cancelled")
            job.join()
            assertThat(cancelled).isTrue()
        }

    companion object {
        private const val TEST_USER_ID = "11111111-1111-4111-8111-111111111111"
        private const val ROTATED_SESSION_JSON =
            """
            {
              "access_token": "new-access-jwt",
              "refresh_token": "rotated-refresh-token",
              "expires_in": 3600,
              "expires_at": 5000,
              "user": {
                "id": "11111111-1111-4111-8111-111111111111",
                "email": "player@rhyvia.app"
              }
            }
            """
        private const val EXPIRES_IN_ONLY_JSON =
            """
            {
              "access_token": "fresh-jwt",
              "refresh_token": "fresh-refresh",
              "expires_in": 1800,
              "user": { "id": "u-1" }
            }
            """
        private const val PKCE_SESSION_JSON =
            """
            {
              "access_token": "pkce-access",
              "refresh_token": "pkce-refresh",
              "expires_at": 9000,
              "user": { "id": "user-pkce", "email": "pkce@rhyvia.app" }
            }
            """
    }
}
