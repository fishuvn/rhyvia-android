package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.SongSearchQuery
import app.rhyvia.android.core.model.SongSortOption
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

class CatalogApiClientTest {
    private val env =
        RhyviaEnvironment(
            name = "staging",
            webOrigin = "https://rhyvia-staging.vercel.app",
            supabaseUrl = "https://example.supabase.co",
            supabaseAnonKey = "public-anon-test-key",
            oauthCallbackScheme = "rhyvia-staging",
        )

    @Test
    fun `decodes golden games fixture and sends public anon headers`() =
        runTest {
            val fixture = requireNotNull(javaClass.classLoader?.getResource("games.v1.json")?.readText())
            var capturedPath = ""
            var capturedApiKey: String? = null
            val client =
                HttpClient(
                    MockEngine { req ->
                        capturedPath = req.url.encodedPath
                        capturedApiKey = req.headers["apikey"]
                        respond(
                            content = fixture,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                )

            val api = CatalogApiClient(client, env, "0.2.0", retryDelayMs = 0L)
            val outcome = api.fetchGames()

            assertThat(capturedPath).isEqualTo("/rest/v1/games")
            assertThat(capturedApiKey).isEqualTo("public-anon-test-key")
            assertThat(outcome).isInstanceOf(ApiOutcome.Success::class.java)
            val games = (outcome as ApiOutcome.Success).data
            assertThat(games).hasSize(2)
            assertThat(games[0].slug).isEqualTo("maimai-dx")
            assertThat(games[1].shortName).isEqualTo("SDVX")
        }

    @Test
    fun `decodes golden songs fixture with facets, missing optional fields, and query parameters`() =
        runTest {
            val fixture = requireNotNull(javaClass.classLoader?.getResource("songs.v1.json")?.readText())
            var capturedQueryParams: Map<String, String> = emptyMap()
            val client =
                HttpClient(
                    MockEngine { req ->
                        capturedQueryParams =
                            req.url.parameters
                                .entries()
                                .associate { it.key to it.value.first() }
                        respond(
                            content = fixture,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                )

            val api = CatalogApiClient(client, env, "0.2.0", retryDelayMs = 0L)
            val outcome =
                api.searchSongs(
                    SongSearchQuery(
                        gameSlug = "maimai-dx",
                        query = "Altale",
                        difficulty = "master",
                        minLevel = 12.0,
                        maxLevel = 14.0,
                        sort = SongSortOption.LEVEL_DESC,
                        page = 1,
                        limit = 24,
                        includeFacets = true,
                    ),
                )

            assertThat(capturedQueryParams["game"]).isEqualTo("maimai-dx")
            assertThat(capturedQueryParams["q"]).isEqualTo("Altale")
            assertThat(capturedQueryParams["difficulty"]).isEqualTo("MASTER")
            assertThat(capturedQueryParams["sort"]).isEqualTo("level_desc")
            assertThat(capturedQueryParams["includeFacets"]).isEqualTo("1")

            assertThat(outcome).isInstanceOf(ApiOutcome.Success::class.java)
            val body = (outcome as ApiOutcome.Success).data
            assertThat(body.songs).hasSize(2)
            assertThat(body.songs[0].charts).hasSize(2)
            assertThat(body.songs[1].bpmText).isNull()
            assertThat(body.songs[1].charts[0].totalNotes).isNull()
            assertThat(body.facets?.genres).containsExactly("GAME & VARIETY", "SDVX ORIGINAL")
            assertThat(body.totalPages).isEqualTo(1)
        }

    @Test
    fun `retries once on transient 503 and succeeds on second attempt`() =
        runTest {
            val fixture = requireNotNull(javaClass.classLoader?.getResource("songs.v1.json")?.readText())
            var attempts = 0
            val client =
                HttpClient(
                    MockEngine {
                        attempts += 1
                        if (attempts == 1) {
                            respond(
                                content = """{"error":"Song catalog service unavailable."}""",
                                status = HttpStatusCode.ServiceUnavailable,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        } else {
                            respond(
                                content = fixture,
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }
                    },
                )

            val api = CatalogApiClient(client, env, "0.2.0", maxReadRetries = 1, retryDelayMs = 0L)
            val outcome = api.searchSongs(SongSearchQuery())
            assertThat(attempts).isEqualTo(2)
            assertThat(outcome).isInstanceOf(ApiOutcome.Success::class.java)
        }

    @Test
    fun `does not retry HTTP 400 validation errors and maps malformed JSON cleanly`() =
        runTest {
            var attempts = 0
            val badReqClient =
                HttpClient(
                    MockEngine {
                        attempts += 1
                        respond(
                            content = """{"error":"Invalid game filter slug."}""",
                            status = HttpStatusCode.BadRequest,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                )
            val badReqOutcome =
                CatalogApiClient(badReqClient, env, "0.2.0", maxReadRetries = 2, retryDelayMs = 0L)
                    .searchSongs(SongSearchQuery())
            assertThat(attempts).isEqualTo(1)
            assertThat((badReqOutcome as ApiOutcome.Failure).error.code).isEqualTo(CanonicalErrorCode.VALIDATION_ERROR)
            assertThat(badReqOutcome.error.retryable).isFalse()

            val malformedClient =
                HttpClient(
                    MockEngine {
                        respond(
                            content = "{not valid json",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                )
            val malformedOutcome =
                CatalogApiClient(malformedClient, env, "0.2.0", maxReadRetries = 1, retryDelayMs = 0L)
                    .searchSongs(SongSearchQuery())
            assertThat((malformedOutcome as ApiOutcome.Failure).error.code).isEqualTo(CanonicalErrorCode.UNAVAILABLE)
            assertThat(malformedOutcome.error.retryable).isFalse()
        }

    @Test
    fun `handles empty results, IOException retries, and propagates CancellationException`() =
        runTest {
            val emptyBody =
                """{"songs":[],"totalCount":0,"page":1,"limit":24,"totalPages":0,"configured":true}"""
            val emptyClient =
                HttpClient(
                    MockEngine {
                        respond(
                            content = emptyBody,
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                )
            val emptyOutcome =
                CatalogApiClient(
                    emptyClient,
                    env,
                    "0.2.0",
                    retryDelayMs = 0L,
                ).searchSongs(SongSearchQuery())
            assertThat((emptyOutcome as ApiOutcome.Success).data.songs).isEmpty()

            var ioAttempts = 0
            val ioClient =
                HttpClient(
                    MockEngine {
                        ioAttempts += 1
                        throw IOException("offline")
                    },
                )
            val ioOutcome =
                CatalogApiClient(ioClient, env, "0.2.0", maxReadRetries = 1, retryDelayMs = 0L)
                    .searchSongs(SongSearchQuery())
            assertThat(ioAttempts).isEqualTo(2)
            assertThat((ioOutcome as ApiOutcome.Failure).error.retryable).isTrue()

            val cancelClient =
                HttpClient(
                    MockEngine {
                        throw CancellationException("user cancelled")
                    },
                )
            var cancelled = false
            try {
                CatalogApiClient(cancelClient, env, "0.2.0", retryDelayMs = 0L).searchSongs(SongSearchQuery())
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertThat(cancelled).isTrue()
        }

    @Test
    fun `parses nested Nextjs maintenance 503 error envelope cleanly`() =
        runTest {
            val maintenanceBody =
                """{"error":{"code":"MAINTENANCE_MODE","message":"Catalog maintenance.",""" +
                    """"retryable":true},"maintenance":{"active":true,"message":"Catalog maintenance."}}"""
            val client =
                HttpClient(
                    MockEngine {
                        respond(
                            content = maintenanceBody,
                            status = HttpStatusCode.ServiceUnavailable,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    },
                )
            val outcome =
                CatalogApiClient(client, env, "0.2.0", maxReadRetries = 0, retryDelayMs = 0L)
                    .searchSongs(SongSearchQuery()) as ApiOutcome.Failure
            assertThat(outcome.error.code).isEqualTo(CanonicalErrorCode.UNAVAILABLE)
            assertThat(outcome.error.retryable).isTrue()
            assertThat(outcome.error.message).isEqualTo("Catalog maintenance.")
        }
}
