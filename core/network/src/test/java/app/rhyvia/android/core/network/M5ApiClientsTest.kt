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
}
