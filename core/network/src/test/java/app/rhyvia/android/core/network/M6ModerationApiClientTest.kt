package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.AbuseReportDraft
import app.rhyvia.android.core.model.AbuseReportReasonCategory
import app.rhyvia.android.core.model.AbuseReportTargetType
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ContentFlagStatus
import app.rhyvia.android.core.model.ForumThreadModerationPatch
import app.rhyvia.android.core.model.ModerationTransitionValidator
import app.rhyvia.android.core.model.ProblemReportStatus
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

@Serializable
private data class M6NetworkGoldenFixture(
    val errorMappingCases: List<M6ErrorMappingCase>,
)

@Serializable
private data class M6ErrorMappingCase(
    val name: String,
    val httpStatus: Int,
    val pgCode: String? = null,
    val rawMessage: String,
    val expectedCanonical: String,
    val expectedRetryable: Boolean,
)

class M6ModerationApiClientTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val env =
        RhyviaEnvironment(
            name = "staging",
            webOrigin = "https://rhyvia-staging.vercel.app",
            supabaseUrl = "https://dfngybicrsbgbdwcefin.supabase.co",
            supabaseAnonKey = "test-anon-key",
            oauthCallbackScheme = "rhyvia",
        )

    @Test
    fun `SupabaseErrorMapper matches every M6 golden moderation and safety error vector`() {
        val text =
            requireNotNull(
                javaClass.classLoader?.getResource("m6-moderation-and-safety-golden.v1.json"),
            ).readText()
        val fixture = json.decodeFromString(M6NetworkGoldenFixture.serializer(), text)
        assertThat(fixture.errorMappingCases).isNotEmpty()
        for (item in fixture.errorMappingCases) {
            val mapped =
                SupabaseErrorMapper.mapStructured(
                    httpStatus = item.httpStatus,
                    pgCode = item.pgCode,
                    rawMessage = item.rawMessage,
                    fallbackLabel = "moderation",
                )
            assertThat(mapped.code.name).isEqualTo(item.expectedCanonical)
            assertThat(mapped.retryable).isEqualTo(item.expectedRetryable)
        }
    }

    @Test
    fun `submitAbuseReport handles success and 23505 duplicate open report`() =
        runTest {
            var count = 0
            val engine =
                MockEngine { request ->
                    count++
                    assertThat(request.method).isEqualTo(HttpMethod.Post)
                    assertThat(request.url.encodedPath).endsWith("/rest/v1/content_flags")
                    if (count == 1) {
                        respond(
                            content = """[{"id":"99999999-9999-4999-8999-999999999999"}]""",
                            status = HttpStatusCode.Created,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    } else {
                        respond(
                            content = """{"code":"23505","message":"duplicate key idx_content_flags_unique_open"}""",
                            status = HttpStatusCode.Conflict,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                }
            val client = ModerationApiClient(HttpClient(engine), env, "0.6.0", json)
            val draft =
                AbuseReportDraft(
                    targetType = AbuseReportTargetType.THREAD,
                    targetId = "22222222-2222-4222-8222-222222222222",
                    reasonCategory = AbuseReportReasonCategory.SPAM,
                    detail = "Spam link",
                )
            val first = client.submitAbuseReport("jwt", "11111111-1111-4111-8111-111111111111", draft)
            assertThat(first).isInstanceOf(ApiOutcome.Success::class.java)
            val second = client.submitAbuseReport("jwt", "11111111-1111-4111-8111-111111111111", draft)
            assertThat((second as ApiOutcome.Failure).error.code).isEqualTo(CanonicalErrorCode.CONFLICT)
        }

    @Test
    fun `moderation RPCs, forum patches, and read-only audit endpoints follow backend contracts`() =
        runTest {
            val paths = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    val path = request.url.encodedPath
                    paths += "${request.method.value}:$path"
                    when {
                        path.endsWith("/rpc/approve_venue_change_request") && paths.size == 1 ->
                            respond(
                                content = """{"code":"P0001","message":"STALE_REVISION"}""",
                                status = HttpStatusCode.BadRequest,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        path.endsWith("/rpc/approve_venue_change_request") ->
                            respond(
                                content = "\"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa\"",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        path.endsWith("/rpc/mod_update_problem_report") ||
                            path.endsWith("/rpc/mod_resolve_content_flag") ->
                            respond(
                                content = "[]",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        path.endsWith("/rest/v1/forum_threads") ->
                            respond(
                                content =
                                    """[{"id":"22222222-2222-4222-8222-222222222222",""" +
                                        """"is_pinned":true,"is_locked":true,"is_hidden":false}]""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        path.endsWith("/rest/v1/forum_posts") ->
                            respond(
                                content = """[{"id":"33333333-3333-4333-8333-333333333333","is_hidden":true}]""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        path.endsWith("/rest/v1/venue_revisions") ->
                            respond(
                                content =
                                    """[{"id":"44444444-4444-4444-8444-444444444444","action":"updated",""" +
                                        """"summary":"Verified hours","created_at":"2026-12-01T15:00:00Z",""" +
                                        """"approver":{"username":"mod_one"}}]""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        else ->
                            respond(
                                content =
                                    """[{"id":"55555555-5555-4555-8555-555555555555","target_type":"post",""" +
                                        """"status":"resolved","resolved_at":"2026-12-01T16:00:00Z",""" +
                                        """"created_at":"2026-12-01T14:00:00Z","resolver":{"username":"mod_one"}}]""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                    }
                }
            val client = ModerationApiClient(HttpClient(engine), env, "0.6.0", json)
            val reqId = "11111111-1111-4111-8111-111111111111"
            val stale = client.approveVenueRequest("jwt", reqId)
            assertThat(ModerationTransitionValidator.isStaleRevisionConflict((stale as ApiOutcome.Failure).error))
                .isTrue()
            val forced = client.approveVenueRequest("jwt", reqId, forceApply = true)
            assertThat((forced as ApiOutcome.Success).value).isEqualTo("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")

            val rep =
                client.updateProblemReport(
                    "jwt",
                    ProblemReportModerationUpdate(
                        reportId = reqId,
                        status = ProblemReportStatus.RESOLVED,
                        resolutionNote = "Fixed buttons",
                        autoRestoreCabinet = true,
                    ),
                )
            assertThat(rep).isInstanceOf(ApiOutcome.Success::class.java)

            val flag = client.resolveContentFlag("jwt", reqId, ContentFlagStatus.RESOLVED, hideTarget = true)
            assertThat(flag).isInstanceOf(ApiOutcome.Success::class.java)

            val threadRes =
                client.moderateForumThread(
                    "jwt",
                    "22222222-2222-4222-8222-222222222222",
                    ForumThreadModerationPatch(isPinned = true, isLocked = true),
                )
            assertThat((threadRes as ApiOutcome.Success).value.isLocked).isTrue()

            val postRes = client.moderateForumPost("jwt", "33333333-3333-4333-8333-333333333333", isHidden = true)
            assertThat((postRes as ApiOutcome.Success).value.isHidden).isTrue()

            val audit = client.fetchModerationAuditHistory("jwt")
            assertThat((audit as ApiOutcome.Success).value).hasSize(2)
            assertThat(audit.value.first().id).isEqualTo("flag-55555555-5555-4555-8555-555555555555")
        }
}
