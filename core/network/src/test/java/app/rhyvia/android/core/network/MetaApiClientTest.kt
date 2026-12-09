package app.rhyvia.android.core.network

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MetaApiClientTest {
    private val env =
        RhyviaEnvironment(
            name = "staging",
            webOrigin = "https://rhyvia-staging.vercel.app",
            supabaseUrl = "",
            supabaseAnonKey = "",
            oauthCallbackScheme = "rhyvia-staging",
        )

    @Test
    fun `decodes golden M0 meta v1 fixture and sends platform headers`() =
        runTest {
            val fixtureText =
                requireNotNull(
                    javaClass.classLoader?.getResource("fixtures/meta.v1.json")?.readText(),
                )
            var capturedPlatform: String? = null
            var capturedVersion: String? = null

            val mockClient =
                HttpClient(
                    MockEngine { request ->
                        capturedPlatform = request.headers["X-Rhyvia-Platform"]
                        capturedVersion = request.headers["X-Rhyvia-App-Version"]
                        respond(
                            content = fixtureText,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    },
                )

            val api = MetaApiClient(mockClient, env, appVersionName = "1.0.0-m1")
            val outcome = api.fetchMeta()

            assertThat(capturedPlatform).isEqualTo("android")
            assertThat(capturedVersion).isEqualTo("1.0.0-m1")
            assertThat(outcome).isInstanceOf(ApiOutcome.Success::class.java)
            val data = (outcome as ApiOutcome.Success).data
            assertThat(data.apiVersion).isEqualTo(1)
            assertThat(data.canonicalDomain).isEqualTo("https://rhyvia.fishu.io.vn")
            assertThat(data.featureFlags.notificationsEnabled).isTrue()
            assertThat(data.mapStyles.light).contains("openfreemap.org")
        }

    @Test
    fun `maps 503 response to retryable UNAVAILABLE error`() =
        runTest {
            val mockClient =
                HttpClient(
                    MockEngine {
                        respond(content = """{"error":"DOWN"}""", status = HttpStatusCode.ServiceUnavailable)
                    },
                )
            val api = MetaApiClient(mockClient, env, appVersionName = "1.0.0-m1")
            val outcome = api.fetchMeta()

            assertThat(outcome).isInstanceOf(ApiOutcome.Failure::class.java)
            val err = (outcome as ApiOutcome.Failure).error
            assertThat(err.retryable).isTrue()
        }
}
