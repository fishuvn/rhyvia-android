package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.InventoryStatus
import app.rhyvia.android.core.model.VenueBoundsQuery
import app.rhyvia.android.core.model.VenueNearbyQuery
import app.rhyvia.android.core.model.VenueStatusFilter
import app.rhyvia.android.core.model.ViewportBounds
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.security.MessageDigest

class VenueApiClientTest {
    private val env =
        RhyviaEnvironment(
            name = "prod",
            webOrigin = "https://rhyvia.fishu.io.vn",
            supabaseUrl = "https://example.supabase.co",
            supabaseAnonKey = "public-anon-key",
            oauthCallbackScheme = "rhyvia",
        )

    private val expectedFixtureChecksums =
        mapOf(
            "venues-bounds.v1.json" to "ac932a16c41ae8a2305ed4ae73bd765f91cb2d200d6ea974820bf7551989a2f6",
            "venue-detail.v1.json" to "96ee0d8ff6646f4ecd7bbd3649566857d4396b1915578bccaf108560505875a5",
        )

    private fun readFixture(name: String): String {
        val bytes =
            requireNotNull(javaClass.classLoader?.getResourceAsStream("fixtures/$name")) {
                "Missing fixture fixtures/$name"
            }.readBytes()
        expectedFixtureChecksums[name]?.let { expectedHash ->
            val digest =
                MessageDigest
                    .getInstance("SHA-256")
                    .digest(bytes)
                    .joinToString("") { "%02x".format(it) }
            assertThat(digest).isEqualTo(expectedHash)
        }
        return bytes.decodeToString()
    }

    @Test
    fun `decodes shared venues-bounds_v1_json fixture, sends all M3 query params, and parses Cache-Control`() =
        runTest {
            val fixtureJson = readFixture("venues-bounds.v1.json")
            var capturedUrl = ""

            val engine =
                MockEngine { request ->
                    capturedUrl = request.url.toString()
                    respond(
                        content = fixtureJson,
                        status = HttpStatusCode.OK,
                        headers =
                            headersOf(
                                HttpHeaders.ContentType to listOf("application/json"),
                                HttpHeaders.CacheControl to listOf("public, s-maxage=30, stale-while-revalidate=120"),
                            ),
                    )
                }

            val client = VenueApiClient(HttpClient(engine), env, "0.1.0-m3", retryDelayMs = 0L)
            val outcome =
                client.fetchVenuesInBounds(
                    VenueBoundsQuery(
                        bounds = ViewportBounds(minLat = 35.0, minLng = 170.0, maxLat = 36.0, maxLng = -170.0),
                        gameSlugs = listOf("maimai-dx", "chunithm"),
                        verifiedOnly = true,
                        workingOnly = true,
                        minCabinets = 4,
                        status = VenueStatusFilter.ACTIVE_ONLY,
                        limit = 250,
                        query = "Shibuya",
                    ),
                )

            assertThat(capturedUrl).contains("/api/venues/bounds")
            assertThat(capturedUrl).contains("minLng=170.0")
            assertThat(capturedUrl).contains("maxLng=-170.0")
            assertThat(capturedUrl).contains("games=maimai-dx%2Cchunithm")
            assertThat(capturedUrl).contains("verifiedOnly=true")
            assertThat(capturedUrl).contains("workingOnly=true")
            assertThat(capturedUrl).contains("minCabinets=4")
            assertThat(capturedUrl).contains("status=active")
            assertThat(capturedUrl).contains("limit=250")
            assertThat(capturedUrl).contains("q=Shibuya")

            val success = outcome as ApiOutcome.Success
            assertThat(success.data.cacheMaxAgeSeconds).isEqualTo(30)
            assertThat(success.data.payload.venues).hasSize(2)
            assertThat(success.data.payload.venues[0].resolvedTotalCabinetCount).isEqualTo(12)
            assertThat(success.data.payload.venues[0].resolvedInventoryStatus).isEqualTo(InventoryStatus.CONFIRMED)
            assertThat(success.data.payload.venues[1].resolvedInventoryStatus).isEqualTo(InventoryStatus.UNKNOWN)
            assertThat(success.data.payload.meta.totalInBounds).isEqualTo(2)
            assertThat(success.data.payload.meta.truncated).isFalse()
        }

    @Test
    fun `decodes shared venue-detail_v1_json fixture and validates slug before hitting network`() =
        runTest {
            val detailJson = readFixture("venue-detail.v1.json")
            var hitCount = 0
            val engine =
                MockEngine {
                    hitCount += 1
                    respond(
                        content = detailJson,
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            val client = VenueApiClient(HttpClient(engine), env, "0.1.0-m3", retryDelayMs = 0L)

            val badSlug = client.fetchVenueDetail("bad_slug--invalid")
            assertThat(badSlug).isInstanceOf(ApiOutcome.Failure::class.java)
            assertThat((badSlug as ApiOutcome.Failure).error.code).isEqualTo(CanonicalErrorCode.VALIDATION_ERROR)
            assertThat(hitCount).isEqualTo(0)

            val ok = client.fetchVenueDetail("gigo-shibuya") as ApiOutcome.Success
            assertThat(hitCount).isEqualTo(1)
            assertThat(ok.data.payload.venue.totalCabinetCount).isEqualTo(2)
            assertThat(ok.data.payload.venue.workingCabinetCount).isEqualTo(1)
            assertThat(ok.data.payload.venue.verifiedAt).isEqualTo("2026-10-12T08:00:00Z")
            assertThat(ok.data.payload.venue.lastInventoryConfirmedAt).isEqualTo("2026-11-29T18:45:00Z")
            assertThat(ok.data.payload.cabinets).hasSize(2)
            assertThat(ok.data.payload.cabinets[0].isWorking).isTrue()
            assertThat(ok.data.payload.cabinets[1].isWorking).isFalse()
            assertThat(ok.data.payload.cabinets[1].hasHighSeverityReport).isTrue()
        }

    @Test
    fun `respects 429 Retry-After without blind retry and retries transient 503 once`() =
        runTest {
            var rateLimitHits = 0
            val engine429 =
                MockEngine {
                    rateLimitHits += 1
                    respond(
                        content = """{"error":"Rate limit exceeded."}""",
                        status = HttpStatusCode.TooManyRequests,
                        headers =
                            headersOf(
                                HttpHeaders.ContentType to listOf("application/json"),
                                HttpHeaders.RetryAfter to listOf("22"),
                            ),
                    )
                }
            val client429 = VenueApiClient(HttpClient(engine429), env, "0.1.0-m3", retryDelayMs = 0L)
            val rateLimited =
                client429.fetchNearbyVenues(VenueNearbyQuery(lat = 35.66, lng = 139.70)) as ApiOutcome.Failure
            assertThat(rateLimitHits).isEqualTo(1)
            assertThat(rateLimited.error.code).isEqualTo(CanonicalErrorCode.RATE_LIMITED)
            assertThat(rateLimited.error.retryAfterSeconds).isEqualTo(22)

            var transientHits = 0
            val engine503 =
                MockEngine {
                    transientHits += 1
                    if (transientHits == 1) {
                        respond(
                            content = """{"error":"Temporary overload"}""",
                            status = HttpStatusCode.ServiceUnavailable,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    } else {
                        respond(
                            content = readFixture("venues-bounds.v1.json"),
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    }
                }
            val client503 = VenueApiClient(HttpClient(engine503), env, "0.1.0-m3", retryDelayMs = 0L)
            val recovered =
                client503.fetchVenuesInBounds(
                    VenueBoundsQuery(ViewportBounds(35.0, 139.0, 36.0, 140.0)),
                )
            assertThat(transientHits).isEqualTo(2)
            assertThat(recovered).isInstanceOf(ApiOutcome.Success::class.java)
        }

    @Test
    fun `propagates CancellationException without swallowing`() =
        runTest {
            val cancelEngine = MockEngine { throw CancellationException("viewport superseded") }
            val cancelClient = VenueApiClient(HttpClient(cancelEngine), env, "0.1.0-m3", retryDelayMs = 0L)
            var cancelled = false
            try {
                cancelClient.fetchVenuesInBounds(
                    VenueBoundsQuery(ViewportBounds(35.0, 139.0, 36.0, 140.0)),
                )
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertThat(cancelled).isTrue()
        }

    @Test
    fun `parses nested Nextjs maintenance 503 error envelope cleanly`() =
        runTest {
            val maintenanceBody =
                """{"error":{"code":"MAINTENANCE_MODE","message":"Scheduled maintenance.",""" +
                    """"retryable":true},"maintenance":{"active":true,"message":"Scheduled maintenance."}}"""
            val engine =
                MockEngine {
                    respond(
                        content = maintenanceBody,
                        status = HttpStatusCode.ServiceUnavailable,
                        headers = headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            val client = VenueApiClient(HttpClient(engine), env, "0.1.0-m3", retryDelayMs = 0L)
            val outcome = client.fetchVenueDetail("gigo-shibuya") as ApiOutcome.Failure
            assertThat(outcome.error.code).isEqualTo(CanonicalErrorCode.UNAVAILABLE)
            assertThat(outcome.error.retryable).isTrue()
            assertThat(outcome.error.message).isEqualTo("Scheduled maintenance.")
        }
}
