package app.rhyvia.android.core.network

import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.MediaCompleteUploadRequest
import app.rhyvia.android.core.model.MediaDeletionStatus
import app.rhyvia.android.core.model.MediaImageVariant
import app.rhyvia.android.core.model.MediaProcessingStatus
import app.rhyvia.android.core.model.MediaPurpose
import app.rhyvia.android.core.model.MediaUploadAuthorizationRequest
import app.rhyvia.android.core.model.MediaUploadGrant
import app.rhyvia.android.core.model.MediaVisibility
import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class MediaApiClientTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val env =
        RhyviaEnvironment(
            name = "staging",
            webOrigin = "https://rhyvia-staging.vercel.app",
            supabaseUrl = "https://dfngybicrsbgbdwcefin.supabase.co",
            supabaseAnonKey = "test-anon-key",
            oauthCallbackScheme = "rhyvia-staging",
        )

    private val mediaId = "33333333-3333-4333-8333-333333333333"
    private val clientReqId = "11111111-1111-4111-8111-111111111111"
    private val entityId = "22222222-2222-4222-8222-222222222222"

    private fun loadCases(): JsonObject {
        val text =
            requireNotNull(
                javaClass.classLoader?.getResource("fixtures/m8-media-contract-golden.v1.json"),
            ).readText()
        return json.parseToJsonElement(text).jsonObject["cases"]!!.jsonObject
    }

    @Test
    fun `uploadMediaPipeline runs authorize, presigned PUT without leaking auth headers, and complete`() =
        runTest {
            val cases = loadCases()
            val captured = CapturedPutHeaders()
            val engine = makePipelineMockEngine(cases, captured)

            val stages = mutableListOf<MediaUploadPipelineStage>()
            val progressValues = mutableListOf<Int>()
            val client = MediaApiClient(HttpClient(engine), env, "0.8.6", json)
            val result =
                client.uploadMediaPipeline(
                    accessToken = "test-jwt",
                    authorizationRequest =
                        MediaUploadAuthorizationRequest(
                            purpose = MediaPurpose.VENUE_PHOTO,
                            mimeType = "image/webp",
                            byteSize = 4,
                            clientRequestId = clientReqId,
                            entityId = entityId,
                        ),
                    bytes = byteArrayOf(1, 2, 3, 4),
                    completeRequest =
                        MediaCompleteUploadRequest(
                            caption = "maimai DX Prism cabinet row",
                            photoType = "cabinet",
                        ),
                    onStageChanged = { stages += it },
                    onProgressPercent = { progressValues += it },
                )

            assertThat(result).isInstanceOf(ApiOutcome.Success::class.java)
            val completed = (result as ApiOutcome.Success).data
            assertThat(completed.mediaId).isEqualTo(mediaId)
            assertThat(completed.status).isEqualTo(MediaProcessingStatus.READY)
            assertThat(completed.exifStripped).isTrue()
            assertThat(completed.idempotentReplay).isFalse()

            assertThat(captured.putCallCount).isEqualTo(1)
            assertThat(captured.authHeader).isNull()
            assertThat(captured.apiKeyHeader).isNull()
            assertThat(captured.platformHeader).isNull()
            assertThat(captured.contentType).contains("image/webp")

            assertThat(stages)
                .containsExactly(
                    MediaUploadPipelineStage.AUTHORIZING,
                    MediaUploadPipelineStage.UPLOADING,
                    MediaUploadPipelineStage.FINALIZING,
                ).inOrder()
            assertThat(progressValues.first()).isEqualTo(0)
            assertThat(progressValues.last()).isEqualTo(100)
        }

    @Test
    fun `maps validation, ownership, and expired upload authorization golden cases`() =
        runTest {
            val cases = loadCases()
            val validReq =
                MediaUploadAuthorizationRequest(
                    purpose = MediaPurpose.VENUE_PHOTO,
                    mimeType = "image/webp",
                    byteSize = 512,
                    clientRequestId = clientReqId,
                    entityId = entityId,
                )

            val valCase = cases["validation_failure"]!!.jsonObject
            val valClient =
                mockClient(
                    valCase["response"]!!.toString(),
                    HttpStatusCode.fromValue(valCase["httpStatus"]!!.jsonPrimitive.int),
                )
            val valRes = valClient.authorizeUpload("jwt", validReq) as ApiOutcome.Failure
            assertThat(valRes.error.code).isEqualTo(CanonicalErrorCode.VALIDATION_ERROR)
            assertThat(valRes.error.retryable).isFalse()

            val ownCase = cases["ownership_failure"]!!.jsonObject
            val ownClient =
                mockClient(
                    ownCase["response"]!!.toString(),
                    HttpStatusCode.fromValue(ownCase["httpStatus"]!!.jsonPrimitive.int),
                )
            val ownRes = ownClient.completeUpload("jwt", mediaId) as ApiOutcome.Failure
            assertThat(ownRes.error.code).isEqualTo(CanonicalErrorCode.FORBIDDEN)
            assertThat(ownRes.error.retryable).isFalse()

            val expCase = cases["expired_upload_authorization"]!!.jsonObject
            val expBody = expCase["response"]!!.toString()
            val expClient = mockClient(expBody, HttpStatusCode.fromValue(expCase["httpStatus"]!!.jsonPrimitive.int))
            val expRes = expClient.completeUpload("jwt", mediaId) as ApiOutcome.Failure
            assertThat(expRes.error.code).isEqualTo(CanonicalErrorCode.UPLOAD_EXPIRED)
            assertThat(expRes.error.retryable).isTrue()

            val mapped410 = SupabaseErrorMapper.mapError(410, expBody, "media upload", json = json)
            assertThat(mapped410.code).isEqualTo(CanonicalErrorCode.UPLOAD_EXPIRED)
            assertThat(mapped410.retryable).isTrue()
        }

    @Test
    fun `maps duplicate completion and private media access denial golden cases`() =
        runTest {
            val cases = loadCases()

            val dupCase = cases["duplicate_completion"]!!.jsonObject
            val dupClient = mockClient(dupCase["response"]!!.toString(), HttpStatusCode.OK)
            val dupRes = dupClient.completeUpload("jwt", mediaId) as ApiOutcome.Success
            assertThat(dupRes.data.idempotentReplay).isTrue()
            assertThat(dupRes.data.status).isEqualTo(MediaProcessingStatus.READY)

            val privCase = cases["private_media_access_denial"]!!.jsonObject
            val privClient =
                mockClient(
                    privCase["response"]!!.toString(),
                    HttpStatusCode.fromValue(privCase["httpStatus"]!!.jsonPrimitive.int),
                )
            val privRes = privClient.resolveMediaUrl("jwt", mediaId, MediaImageVariant.DETAIL) as ApiOutcome.Failure
            assertThat(privRes.error.code).isEqualTo(CanonicalErrorCode.FORBIDDEN)
            assertThat(privRes.error.retryable).isFalse()
        }

    private fun makePipelineMockEngine(
        cases: JsonObject,
        captured: CapturedPutHeaders,
    ): MockEngine {
        val authRespText = cases["upload_authorization_success"]!!.jsonObject["response"]!!.toString()
        val completeRespText = cases["completion_success"]!!.jsonObject["response"]!!.toString()
        return MockEngine { request ->
            when {
                request.method == HttpMethod.Post &&
                    request.url.encodedPath == "/api/v1/media/upload-authorizations" -> {
                    assertThat(request.headers[HttpHeaders.Authorization]).isEqualTo("Bearer test-jwt")
                    respond(authRespText, HttpStatusCode.Created, jsonHeaders)
                }
                request.method == HttpMethod.Put &&
                    request.url.host.endsWith("r2.cloudflarestorage.com") -> {
                    captured.putCallCount++
                    captured.authHeader = request.headers[HttpHeaders.Authorization]
                    captured.apiKeyHeader = request.headers["apikey"]
                    captured.platformHeader = request.headers["X-Rhyvia-Platform"]
                    captured.contentType =
                        request.headers[HttpHeaders.ContentType] ?: request.body.contentType?.toString()
                    respond("", HttpStatusCode.OK)
                }
                request.method == HttpMethod.Post &&
                    request.url.encodedPath == "/api/v1/media/$mediaId/complete" -> {
                    assertThat(request.headers[HttpHeaders.Authorization]).isEqualTo("Bearer test-jwt")
                    respond(completeRespText, HttpStatusCode.OK, jsonHeaders)
                }
                else -> error("Unexpected request: ${request.method} ${request.url}")
            }
        }
    }

    private data class CapturedPutHeaders(
        var putCallCount: Int = 0,
        var authHeader: String? = "unset",
        var apiKeyHeader: String? = "unset",
        var platformHeader: String? = "unset",
        var contentType: String? = null,
    )

    @Test
    fun `handles deletion success, deletion retry 202, missing object 404 and 200, and resolveMediaUrl`() =
        runTest {
            val cases = loadCases()

            // deletion_success (200)
            val delOk = cases["deletion_success"]!!.jsonObject
            val delOkClient = mockClient(delOk["response"]!!.toString(), HttpStatusCode.OK)
            val delOkRes = delOkClient.deleteMedia("jwt", mediaId) as ApiOutcome.Success
            assertThat(delOkRes.data.deletionStatus).isEqualTo(MediaDeletionStatus.DELETED)
            assertThat(delOkRes.data.retryable).isFalse()

            // deletion_retry (202)
            val delRetry = cases["deletion_retry"]!!.jsonObject
            val delRetryClient = mockClient(delRetry["response"]!!.toString(), HttpStatusCode.Accepted)
            val delRetryRes = delRetryClient.deleteMedia("jwt", mediaId) as ApiOutcome.Success
            assertThat(delRetryRes.data.deletionStatus).isEqualTo(MediaDeletionStatus.QUEUED)
            assertThat(delRetryRes.data.retryable).isTrue()

            // missing_object (404 on complete, 200 idempotentReplay=true on delete)
            val missing = cases["missing_object"]!!.jsonObject
            val missingCompleteClient =
                mockClient(missing["completeResponse"]!!.toString(), HttpStatusCode.NotFound)
            val missingComplete = missingCompleteClient.completeUpload("jwt", mediaId) as ApiOutcome.Failure
            assertThat(missingComplete.error.code).isEqualTo(CanonicalErrorCode.NOT_FOUND)
            assertThat(missingComplete.error.retryable).isFalse()

            val missingDeleteClient = mockClient(missing["deleteResponse"]!!.toString(), HttpStatusCode.OK)
            val missingDelete = missingDeleteClient.deleteMedia("jwt", mediaId) as ApiOutcome.Success
            assertThat(missingDelete.data.deletionStatus).isEqualTo(MediaDeletionStatus.DELETED)
            assertThat(missingDelete.data.idempotentReplay).isTrue()

            // resolveMediaUrl happy path with variant query param
            val resolveEngine =
                MockEngine { req ->
                    assertThat(req.method).isEqualTo(HttpMethod.Get)
                    assertThat(req.url.encodedPath).isEqualTo("/api/v1/media/$mediaId/url")
                    assertThat(req.url.parameters["variant"]).isEqualTo("card")
                    respond(
                        """
                        {
                          "mediaId": "$mediaId",
                          "variant": "card",
                          "visibility": "public",
                          "url": "https://media-staging.rhyvia.app/card.webp",
                          "cacheControl": "public, max-age=31536000, immutable"
                        }
                        """.trimIndent(),
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                }
            val resolveClient = MediaApiClient(HttpClient(resolveEngine), env, "0.8.6", json)
            val resolved = resolveClient.resolveMediaUrl(null, mediaId, MediaImageVariant.CARD) as ApiOutcome.Success
            assertThat(resolved.data.visibility).isEqualTo(MediaVisibility.PUBLIC)
            assertThat(resolved.data.variant).isEqualTo(MediaImageVariant.CARD)
        }

    @Test
    fun `presigned PUT filters Content-Length safely via ByteArrayContent and rejects mismatched length`() =
        runTest {
            var observedContentLength: Long? = null
            var observedContentType: String? = null
            var observedCustomHeader: String? = null
            var networkCalls = 0
            val engine =
                MockEngine { req ->
                    networkCalls++
                    observedContentLength = req.body.contentLength
                    observedContentType = req.body.contentType?.toString()
                    observedCustomHeader = req.headers["x-amz-meta-test"]
                    respond("", HttpStatusCode.OK)
                }
            val client = MediaApiClient(HttpClient(engine), env, "0.8.6", json)
            val payload = byteArrayOf(10, 20, 30, 40)

            val matchingGrant =
                MediaUploadGrant(
                    method = "PUT",
                    url = "https://acct.r2.cloudflarestorage.com/bucket/key.webp?X-Amz-Signature=ok",
                    headers =
                        mapOf(
                            "Content-Type" to "image/webp",
                            "Content-Length" to "4",
                            "x-amz-meta-test" to "preserved",
                        ),
                    expiresAt = "2026-12-03T01:00:00Z",
                )
            val ok = client.uploadBytesToPresignedUrl(matchingGrant, payload, "image/webp")
            assertThat(ok).isInstanceOf(ApiOutcome.Success::class.java)
            assertThat(networkCalls).isEqualTo(1)
            assertThat(observedContentLength).isEqualTo(4L)
            assertThat(observedContentType).contains("image/webp")
            assertThat(observedCustomHeader).isEqualTo("preserved")

            val mismatchedGrant =
                matchingGrant.copy(
                    headers =
                        mapOf(
                            "Content-Type" to "image/webp",
                            "Content-Length" to "999",
                        ),
                )
            val bad = client.uploadBytesToPresignedUrl(mismatchedGrant, payload, "image/webp") as ApiOutcome.Failure
            assertThat(bad.error.code).isEqualTo(CanonicalErrorCode.VALIDATION_ERROR)
            assertThat(bad.error.retryable).isFalse()
            assertThat(networkCalls).isEqualTo(1)
        }

    @Test
    fun `rethrows CancellationException without swallowing cancellation`() =
        runTest {
            val engine =
                MockEngine {
                    suspendCancellableCoroutine<Nothing> { _ -> }
                }
            val client = MediaApiClient(HttpClient(engine), env, "0.8.6", json)
            var caughtCancellation = false
            val job =
                launch {
                    try {
                        client.deleteMedia("jwt", mediaId)
                    } catch (ce: CancellationException) {
                        caughtCancellation = true
                        throw ce
                    }
                }
            testScheduler.runCurrent()
            job.cancel("cancelled by user")
            job.join()
            assertThat(caughtCancellation).isTrue()
        }

    @Test
    fun `maps production media unconfigured, route mismatch, bucket collision, and maintenance errors`() =
        runTest {
            val unconfiguredNoFlag =
                mockClient(
                    """{"code":"UNCONFIGURED","error":"Media pipeline unconfigured."}""",
                    HttpStatusCode.ServiceUnavailable,
                ).deleteMedia("jwt", mediaId) as ApiOutcome.Failure
            assertThat(unconfiguredNoFlag.error.code).isEqualTo(CanonicalErrorCode.UNAVAILABLE)
            assertThat(unconfiguredNoFlag.error.retryable).isFalse()
            assertThat(unconfiguredNoFlag.error.message).isEqualTo("Media pipeline unconfigured.")

            val collision =
                mockClient(
                    """{"code":"PRODUCTION_BUCKET_COLLISION","error":"Bucket collision.","retryable":false}""",
                    HttpStatusCode.ServiceUnavailable,
                ).deleteMedia("jwt", mediaId) as ApiOutcome.Failure
            assertThat(collision.error.code).isEqualTo(CanonicalErrorCode.UNAVAILABLE)
            assertThat(collision.error.retryable).isFalse()

            val routeMismatch =
                mockClient(
                    """{"code":"STORAGE_ROUTE_MISMATCH","error":"Bucket routing mismatch.","retryable":false}""",
                    HttpStatusCode.Conflict,
                ).deleteMedia("jwt", mediaId) as ApiOutcome.Failure
            assertThat(routeMismatch.error.code).isEqualTo(CanonicalErrorCode.CONFLICT)
            assertThat(routeMismatch.error.retryable).isFalse()
            assertThat(routeMismatch.error.message).isEqualTo("Bucket routing mismatch.")

            val maintenance =
                mockClient(
                    """{"error":{"code":"MAINTENANCE_MODE","message":"Uploads paused.","retryable":true},""" +
                        """"maintenance":{"active":true,"message":"Uploads paused."}}""",
                    HttpStatusCode.ServiceUnavailable,
                ).deleteMedia("jwt", mediaId) as ApiOutcome.Failure
            assertThat(maintenance.error.code).isEqualTo(CanonicalErrorCode.UNAVAILABLE)
            assertThat(maintenance.error.retryable).isTrue()
            assertThat(maintenance.error.message).isEqualTo("Uploads paused.")
        }

    private fun mockClient(
        body: String,
        status: HttpStatusCode,
    ): MediaApiClient {
        val engine =
            MockEngine {
                respond(content = body, status = status, headers = jsonHeaders)
            }
        return MediaApiClient(HttpClient(engine), env, "0.8.6", json)
    }
}
