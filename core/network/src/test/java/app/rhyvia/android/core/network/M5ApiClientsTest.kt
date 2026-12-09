package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.ForumReplyDraft
import app.rhyvia.android.core.model.ForumSortOption
import app.rhyvia.android.core.model.ForumThreadDraft
import app.rhyvia.android.core.model.ProfileEditDraft
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Test

class M5ApiClientsTest {
    private val env =
        RhyviaEnvironment(
            name = "staging",
            webOrigin = "https://rhyvia-staging.vercel.app",
            supabaseUrl = "https://dfngybicrsbgbdwcefin.supabase.co",
            supabaseAnonKey = "test-anon-key",
            oauthCallbackScheme = "rhyvia",
        )
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GoldenFixture(
        val accountDeleteErrorCases: List<DeleteErrorCase>,
    )

    @Serializable
    private data class DeleteErrorCase(
        val httpStatus: Int,
        val errorCode: String,
        val expectedCanonical: String,
        val expectedRetryable: Boolean,
    )

    @Test
    fun `forum client queries threads with ilike escaping and sends idempotent writes`() =
        runTest {
            val captured = mutableListOf<String>()
            val engine = buildForumEngine(captured)
            val client = ForumApiClient(HttpClient(engine), env, "0.5.0")

            val listRes =
                client.fetchThreads(
                    ForumThreadQuery(
                        categoryId = "00000000-0000-4000-8000-000000000001",
                        searchQuery = "maimai*100%",
                        sort = ForumSortOption.MOST_DISCUSSED,
                    ),
                )
            assertThat(listRes).isInstanceOf(ApiOutcome.Success::class.java)
            assertThat((listRes as ApiOutcome.Success).data.first().author.displayLabel).isEqualTo("Deleted User")

            val created =
                client.createThread(
                    accessToken = "jwt",
                    authorId = "11111111-1111-4111-8111-111111111111",
                    draft =
                        ForumThreadDraft(
                            categoryId = "00000000-0000-4000-8000-000000000001",
                            title = "Hanoi cabinets",
                            body = "Sharing cabinet updates.",
                            clientRequestId = "22222222-2222-4222-8222-222222222222",
                        ),
                )
            assertThat(created).isInstanceOf(ApiOutcome.Success::class.java)

            val reply =
                client.createReply(
                    accessToken = "jwt",
                    authorId = "11111111-1111-4111-8111-111111111111",
                    draft =
                        ForumReplyDraft(
                            threadId = "33333333-3333-4333-8333-333333333333",
                            body = "Thanks!",
                            clientRequestId = "44444444-4444-4444-8444-444444444444",
                        ),
                )
            assertThat(reply).isInstanceOf(ApiOutcome.Success::class.java)
            assertThat(captured).hasSize(3)
        }

    private fun buildForumEngine(captured: MutableList<String>): MockEngine =
        MockEngine { req ->
            captured += "${req.method.value} ${req.url.encodedPathAndQuery}"
            when {
                req.method == HttpMethod.Get && req.url.encodedPath.endsWith("/rest/v1/forum_threads") ->
                    respond(
                        content =
                            """[{"id":"33333333-3333-4333-8333-333333333333",""" +
                                """"category_id":"00000000-0000-4000-8000-000000000001",""" +
                                """"title":"Hanoi cabinets","body":"Body text",""" +
                                """"reply_count":2,"last_activity_at":"2026-12-01T15:00:00Z",""" +
                                """"created_at":"2026-12-01T14:00:00Z","profiles":null}]""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                req.method == HttpMethod.Post && req.url.encodedPath.endsWith("/rest/v1/forum_threads") -> {
                    val bodyText = (req.body as TextContent).text
                    assertThat(bodyText).contains("22222222-2222-4222-8222-222222222222")
                    respond(
                        content =
                            """[{"id":"33333333-3333-4333-8333-333333333333",""" +
                                """"category_id":"00000000-0000-4000-8000-000000000001",""" +
                                """"title":"Hanoi cabinets","body":"Sharing cabinet updates.",""" +
                                """"reply_count":0,"last_activity_at":"2026-12-01T15:00:00Z",""" +
                                """"created_at":"2026-12-01T15:00:00Z"}]""",
                        status = HttpStatusCode.Created,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
                req.method == HttpMethod.Post && req.url.encodedPath.endsWith("/rest/v1/forum_posts") -> {
                    val bodyText = (req.body as TextContent).text
                    assertThat(bodyText).contains("44444444-4444-4444-8444-444444444444")
                    respond(
                        content =
                            """[{"id":"55555555-5555-4555-8555-555555555555",""" +
                                """"thread_id":"33333333-3333-4333-8333-333333333333",""" +
                                """"body":"Thanks!","created_at":"2026-12-01T15:01:00Z"}]""",
                        status = HttpStatusCode.Created,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
                else -> respond(content = "{}", status = HttpStatusCode.NotFound)
            }
        }

    @Test
    fun `profile update never serializes privileged fields and account delete maps golden errors`() =
        runTest {
            var capturedPatchBody = ""
            val engine =
                MockEngine { req ->
                    if (req.method == HttpMethod.Patch && req.url.encodedPath.endsWith("/rest/v1/profiles")) {
                        capturedPatchBody = (req.body as TextContent).text
                        respond(
                            content =
                                """[{"id":"11111111-1111-4111-8111-111111111111",""" +
                                    """"username":"fishu_jp","display_name":"Fishu",""" +
                                    """"bio":"Rhythm player","home_country":"JP",""" +
                                    """"role":"user","is_banned":false}]""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    } else {
                        respond(
                            content =
                                """{"deleted":true,"idempotent":false,""" +
                                    """"storageRemoved":{"venueMedia":1,"reportMedia":0}}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                }
            val client = ProfileAndAccountApiClient(HttpClient(engine), env, "0.5.0")
            val updated =
                client.updateMyProfile(
                    accessToken = "jwt",
                    userId = "11111111-1111-4111-8111-111111111111",
                    draft = ProfileEditDraft("fishu_jp", "Fishu", "Rhythm player", "jp"),
                )
            assertThat(updated).isInstanceOf(ApiOutcome.Success::class.java)
            assertThat(capturedPatchBody).doesNotContain("role")
            assertThat(capturedPatchBody).doesNotContain("is_banned")

            val deleted = client.deleteAccount("jwt", "DELETE")
            assertThat((deleted as ApiOutcome.Success).data.deleted).isTrue()

            val raw =
                requireNotNull(javaClass.classLoader?.getResourceAsStream("m5-markdown-and-forum-golden.v1.json"))
                    .bufferedReader()
                    .readText()
            val fixture = json.decodeFromString<GoldenFixture>(raw)
            fixture.accountDeleteErrorCases.forEach { tc ->
                val errEngine =
                    MockEngine {
                        respond(
                            content = """{"error":"${tc.errorCode}","message":"err"}""",
                            status = HttpStatusCode.fromValue(tc.httpStatus),
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                val errClient = ProfileAndAccountApiClient(HttpClient(errEngine), env, "0.5.0")
                val res = errClient.deleteAccount("jwt", "DELETE") as ApiOutcome.Failure
                assertThat(res.error.code).isEqualTo(CanonicalErrorCode.valueOf(tc.expectedCanonical))
                assertThat(res.error.retryable).isEqualTo(tc.expectedRetryable)
            }
        }

    @Test
    fun `forum client hydrates authors via get_public_profiles RPC without profiles join`() =
        runTest {
            val authorA = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
            val authorDeleted = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"
            var capturedSelect = ""
            var rpcPayload = ""
            val engine =
                MockEngine { req ->
                    when {
                        req.method == HttpMethod.Get && req.url.encodedPath.endsWith("/rest/v1/forum_threads") -> {
                            capturedSelect = req.url.parameters["select"].orEmpty()
                            respond(
                                content =
                                    """[{"id":"33333333-3333-4333-8333-333333333333",""" +
                                        """"category_id":"00000000-0000-4000-8000-000000000001",""" +
                                        """"author_id":"$authorA","title":"Active thread","body":"Body",""" +
                                        """"reply_count":1,"last_activity_at":"2026-12-09T10:00:00Z",""" +
                                        """"created_at":"2026-12-09T09:00:00Z"},""" +
                                        """{"id":"44444444-4444-4444-8444-444444444444",""" +
                                        """"category_id":"00000000-0000-4000-8000-000000000001",""" +
                                        """"author_id":"$authorDeleted","title":"Old thread","body":"Body",""" +
                                        """"reply_count":0,"last_activity_at":"2026-12-09T08:00:00Z",""" +
                                        """"created_at":"2026-12-09T08:00:00Z"}]""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }
                        req.method == HttpMethod.Post &&
                            req.url.encodedPath.endsWith("/rest/v1/rpc/get_public_profiles") -> {
                            rpcPayload = (req.body as TextContent).text
                            respond(
                                content =
                                    """[{"id":"$authorA","username":"riko_jp",""" +
                                        """"display_name":"Riko","avatar_url":null}]""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        }
                        else -> respond(content = "[]", status = HttpStatusCode.NotFound)
                    }
                }

            val client = ForumApiClient(HttpClient(engine), env, "0.5.0")
            val result = client.fetchThreads(ForumThreadQuery()) as ApiOutcome.Success
            assertThat(capturedSelect).doesNotContain("profiles!")
            assertThat(rpcPayload).contains("p_user_ids")
            assertThat(rpcPayload).contains(authorA)
            assertThat(rpcPayload).contains(authorDeleted)
            assertThat(result.data[0].author.username).isEqualTo("riko_jp")
            assertThat(result.data[0].author.displayLabel).isEqualTo("Riko")
            assertThat(result.data[1].author.displayLabel).isEqualTo("Deleted User")
        }

    @Test
    fun `forum client falls back safely when get_public_profiles RPC fails on write`() =
        runTest {
            val authorA = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
            val engine =
                MockEngine { req ->
                    when {
                        req.method == HttpMethod.Post && req.url.encodedPath.endsWith("/rest/v1/forum_threads") ->
                            respond(
                                content =
                                    """[{"id":"33333333-3333-4333-8333-333333333333",""" +
                                        """"category_id":"00000000-0000-4000-8000-000000000001",""" +
                                        """"author_id":"$authorA","title":"New thread","body":"Body text",""" +
                                        """"reply_count":0,"last_activity_at":"2026-12-09T10:00:00Z",""" +
                                        """"created_at":"2026-12-09T10:00:00Z"}]""",
                                status = HttpStatusCode.Created,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        req.method == HttpMethod.Post &&
                            req.url.encodedPath.endsWith("/rest/v1/rpc/get_public_profiles") ->
                            respond(
                                content = """{"message":"temporary failure"}""",
                                status = HttpStatusCode.ServiceUnavailable,
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        else -> respond(content = "{}", status = HttpStatusCode.NotFound)
                    }
                }

            val client = ForumApiClient(HttpClient(engine), env, "0.5.0")
            val created =
                client.createThread(
                    accessToken = "jwt",
                    authorId = authorA,
                    draft =
                        ForumThreadDraft(
                            categoryId = "00000000-0000-4000-8000-000000000001",
                            title = "New thread",
                            body = "Body text",
                            clientRequestId = "22222222-2222-4222-8222-222222222222",
                        ),
                ) as ApiOutcome.Success
            assertThat(created.data.author.displayLabel).isEqualTo("Community Member")
        }

    @Test
    fun `profile update serializes explicit nulls when optional fields are cleared`() =
        runTest {
            var capturedPatchBody = ""
            val engine =
                MockEngine { req ->
                    capturedPatchBody = (req.body as TextContent).text
                    respond(
                        content =
                            """[{"id":"11111111-1111-4111-8111-111111111111",""" +
                                """"username":"fishu_jp","display_name":null,"bio":null,""" +
                                """"home_country":null,"role":"user","is_banned":false}]""",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val client = ProfileAndAccountApiClient(HttpClient(engine), env, "0.5.0")
            val updated =
                client.updateMyProfile(
                    accessToken = "jwt",
                    userId = "11111111-1111-4111-8111-111111111111",
                    draft = ProfileEditDraft("fishu_jp", "", "", ""),
                )
            assertThat(updated).isInstanceOf(ApiOutcome.Success::class.java)
            assertThat(capturedPatchBody).contains("\"display_name\":null")
            assertThat(capturedPatchBody).contains("\"bio\":null")
            assertThat(capturedPatchBody).contains("\"home_country\":null")
            assertThat(capturedPatchBody).doesNotContain("role")
            assertThat(capturedPatchBody).doesNotContain("is_banned")
        }

    @Test
    fun `account delete rejects unverified 2xx payloads`() =
        runTest {
            val unverifiedBodies = listOf("""{"deleted":false}""", "{}", "not-json")
            unverifiedBodies.forEach { body ->
                val engine =
                    MockEngine {
                        respond(
                            content = body,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                val res =
                    ProfileAndAccountApiClient(HttpClient(engine), env, "0.5.0")
                        .deleteAccount("jwt", "DELETE") as ApiOutcome.Failure
                assertThat(res.error.code).isEqualTo(CanonicalErrorCode.UNAVAILABLE)
                assertThat(res.error.retryable).isTrue()
            }
        }

    @Test
    fun `account delete maps PR 17 conflict and staging guard errors`() =
        runTest {
            val errorCases =
                listOf(
                    Triple(
                        HttpStatusCode.Conflict,
                        """{"error":"ACCOUNT_DELETION_IN_PROGRESS","message":"Deletion active","retryable":true}""",
                        Pair(CanonicalErrorCode.CONFLICT, true),
                    ),
                    Triple(
                        HttpStatusCode.Conflict,
                        """{"error":"ACCOUNT_DELETION_CONFLICT","message":"Retry delete","retryable":true}""",
                        Pair(CanonicalErrorCode.CONFLICT, true),
                    ),
                    Triple(
                        HttpStatusCode.Forbidden,
                        """{"error":"STAGING_ACCOUNT_ACTION_BLOCKED","message":"Staging blocked","retryable":false}""",
                        Pair(CanonicalErrorCode.FORBIDDEN, false),
                    ),
                    Triple(
                        HttpStatusCode.InternalServerError,
                        """{"error":"UNCONFIGURED","message":"Missing service key"}""",
                        Pair(CanonicalErrorCode.UNAVAILABLE, false),
                    ),
                    Triple(
                        HttpStatusCode.InternalServerError,
                        """{"error":"INTERNAL_ERROR","message":"Temporary error","retryable":true}""",
                        Pair(CanonicalErrorCode.UNAVAILABLE, true),
                    ),
                )
            errorCases.forEach { (status, body, expected) ->
                val engine =
                    MockEngine {
                        respond(
                            content = body,
                            status = status,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                val res =
                    ProfileAndAccountApiClient(HttpClient(engine), env, "0.5.0")
                        .deleteAccount("jwt", "DELETE") as ApiOutcome.Failure
                assertThat(res.error.code).isEqualTo(expected.first)
                assertThat(res.error.retryable).isEqualTo(expected.second)
            }
        }
}
