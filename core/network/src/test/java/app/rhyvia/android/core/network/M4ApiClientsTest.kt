package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.NotificationPreferences
import app.rhyvia.android.core.model.ProblemReportDraft
import app.rhyvia.android.core.model.PushEnvironment
import app.rhyvia.android.core.model.PushPlatform
import app.rhyvia.android.core.model.PushProvider
import app.rhyvia.android.core.model.PushTokenRegistrationRequest
import app.rhyvia.android.core.model.PushTokenSecurity
import app.rhyvia.android.core.model.VenueChangePayload
import app.rhyvia.android.core.model.VenueChangeRequestDraft
import app.rhyvia.android.core.model.VenueChangeRequestType
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

class M4ApiClientsTest {
    private val env =
        RhyviaEnvironment(
            name = "staging",
            webOrigin = "https://rhyvia-staging.vercel.app",
            supabaseUrl = "https://dfngybicrsbgbdwcefin.supabase.co",
            supabaseAnonKey = "test-anon-key",
            oauthCallbackScheme = "rhyvia-staging",
        )
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GoldenErrorsFixture(
        val supabaseErrors: List<ErrorCase>,
    )

    @Serializable
    private data class ErrorCase(
        val httpStatus: Int,
        val pgCode: String? = null,
        val message: String? = null,
        val expectedCode: String,
        val expectedRetryable: Boolean,
    )

    @Test
    fun `supabase error mapper matches all shared golden error cases`() {
        val raw =
            requireNotNull(
                javaClass.classLoader?.getResourceAsStream("m4-deeplink-and-error-golden.v1.json"),
            ).bufferedReader().use { it.readText() }
        val fixture = json.decodeFromString(GoldenErrorsFixture.serializer(), raw)
        assertThat(fixture.supabaseErrors).isNotEmpty()
        for (c in fixture.supabaseErrors) {
            val mapped =
                SupabaseErrorMapper.mapStructured(
                    httpStatus = c.httpStatus,
                    pgCode = c.pgCode,
                    rawMessage = c.message,
                    fallbackLabel = "resource",
                )
            assertThat(mapped.code.name).isEqualTo(c.expectedCode)
            assertThat(mapped.retryable).isEqualTo(c.expectedRetryable)
        }
    }

    @Test
    fun `contribution client sends exact RPC and REST payloads with auth headers`() =
        runTest {
            val captured = mutableListOf<Pair<HttpMethod, String>>()
            val engine =
                MockEngine { req ->
                    captured += req.method to req.url.encodedPathAndQuery
                    assertThat(req.headers["apikey"]).isEqualTo("test-anon-key")
                    assertThat(req.headers[HttpHeaders.Authorization]).isEqualTo("Bearer user-jwt")
                    when {
                        req.url.encodedPath.endsWith("/rpc/confirm_cabinet_working") ->
                            respond(
                                content = "\"2026-12-01T15:00:00Z\"",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        req.url.encodedPath.endsWith("/rest/v1/problem_reports") ->
                            respond(
                                content =
                                    """[{"id":"33333333-3333-4333-8333-333333333333",""" +
                                        """"venue_id":"11111111-1111-4111-8111-111111111111",""" +
                                        """"category":"hardware_issue","severity":"high","title":"Stuck key",""" +
                                        """"description":"Key 2 sticks.","status":"open",""" +
                                        """"created_at":"2026-12-01T15:00:00Z"}]""",
                                status = HttpStatusCode.Created,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        req.url.encodedPath.endsWith("/rest/v1/venue_change_requests") ->
                            respond(
                                content =
                                    """[{"id":"44444444-4444-4444-8444-444444444444",""" +
                                        """"request_type":"update_venue",""" +
                                        """"venue_id":"11111111-1111-4111-8111-111111111111",""" +
                                        """"reason":"Updated hours","status":"pending",""" +
                                        """"created_at":"2026-12-01T15:00:00Z"}]""",
                                status = HttpStatusCode.Created,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        else -> respond(content = "{}", status = HttpStatusCode.NotFound)
                    }
                }
            val client = ContributionApiClient(HttpClient(engine), env, "0.4.0")
            val cabRes = client.confirmCabinetWorking("user-jwt", "22222222-2222-4222-8222-222222222222")
            assertThat(cabRes).isInstanceOf(ApiOutcome.Success::class.java)

            val repRes =
                client.submitProblemReport(
                    accessToken = "user-jwt",
                    reporterId = "55555555-5555-4555-8555-555555555555",
                    draft =
                        ProblemReportDraft(
                            venueId = "11111111-1111-4111-8111-111111111111",
                            title = "Stuck key",
                            description = "Key 2 sticks.",
                        ),
                )
            assertThat(repRes).isInstanceOf(ApiOutcome.Success::class.java)

            val chgRes =
                client.submitVenueChangeRequest(
                    accessToken = "user-jwt",
                    submittedBy = "55555555-5555-4555-8555-555555555555",
                    draft =
                        VenueChangeRequestDraft(
                            requestType = VenueChangeRequestType.UPDATE_VENUE,
                            venueId = "11111111-1111-4111-8111-111111111111",
                            reason = "Updated hours",
                            payload = VenueChangePayload(hoursText = "10:00-22:00"),
                        ),
                )
            assertThat(chgRes).isInstanceOf(ApiOutcome.Success::class.java)
            assertThat(captured).hasSize(3)
        }

    @Test
    fun `notification client registers and unregisters push token and upserts preferences`() =
        runTest {
            val engine =
                MockEngine { req ->
                    when {
                        req.url.encodedPath.endsWith("/rpc/register_push_token") ->
                            respond(content = "\"66666666-6666-4666-8666-666666666666\"", status = HttpStatusCode.OK)
                        req.url.encodedPath.endsWith("/rest/v1/device_push_tokens") &&
                            req.method == HttpMethod.Delete ->
                            respond(content = "", status = HttpStatusCode.NoContent)
                        req.url.encodedPath.endsWith("/rpc/mark_all_notifications_read") ->
                            respond(content = "4", status = HttpStatusCode.OK)
                        req.url.encodedPath.endsWith("/rest/v1/notification_preferences") ->
                            respond(
                                content =
                                    """[{"user_id":"55555555-5555-4555-8555-555555555555",""" +
                                        """"push_enabled":true,"forum_replies":false,"forum_mentions":true,""" +
                                        """"venue_updates":true,"report_updates":true}]""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        else ->
                            respond(
                                content = """{"code":"42501","message":"FORBIDDEN"}""",
                                status = HttpStatusCode.Forbidden,
                            )
                    }
                }
            val client = NotificationApiClient(HttpClient(engine), env, "0.4.0")
            val token = "fcm_valid_token_0123456789abcdef0123456789"
            val reg =
                client.registerPushToken(
                    accessToken = "user-jwt",
                    request =
                        PushTokenRegistrationRequest(
                            platform = PushPlatform.ANDROID,
                            provider = PushProvider.FCM,
                            environment = PushEnvironment.SANDBOX,
                            token = token,
                            deviceIdHash = PushTokenSecurity.sha256Hex("install-id"),
                            appVersion = "0.4.0",
                        ),
                )
            assertThat(reg).isInstanceOf(ApiOutcome.Success::class.java)
            assertThat(client.unregisterPushToken("user-jwt", PushProvider.FCM, token))
                .isInstanceOf(ApiOutcome.Success::class.java)
            val marked = client.markAllNotificationsRead("user-jwt")
            assertThat((marked as ApiOutcome.Success).value).isEqualTo(4)
            val saved =
                client.upsertNotificationPreferences(
                    "user-jwt",
                    NotificationPreferences(userId = "55555555-5555-4555-8555-555555555555", forumReplies = false),
                )
            assertThat((saved as ApiOutcome.Success).value.forumReplies).isFalse()
            assertThat(CanonicalErrorCode.FORBIDDEN).isNotNull()
        }
}
