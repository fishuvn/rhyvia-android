package app.rhyvia.android.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import org.junit.Test

@Serializable
private data class M8GoldenFixture(
    val schemaVersion: String,
    val milestone: String,
    val variantPolicy: M8VariantPolicy,
    val cases: Map<String, JsonObject>,
)

@Serializable
private data class M8VariantPolicy(
    val approvedVariants: List<String>,
    val maxDimensionPx: Map<String, Int>,
    val purposeVariants: Map<String, List<String>>,
    val maxUploadBytes: Map<String, Long>,
    val allowedMimeTypes: List<String>,
)

@Serializable
private data class UploadAuthorizationSuccessCase(
    val request: MediaUploadAuthorizationRequest,
    val httpStatus: Int,
    val response: MediaUploadAuthorizationResponse,
)

@Serializable
private data class CompletionSuccessCase(
    val request: MediaCompleteUploadRequest? = null,
    val httpStatus: Int,
    val response: MediaCompleteUploadResponse,
)

@Serializable
private data class ErrorCase(
    val httpStatus: Int,
    val expectedCanonicalCode: String,
    val retryable: Boolean,
    val response: MediaApiErrorEnvelope,
)

@Serializable
private data class ProcessingStatesCase(
    val allowedStates: List<MediaProcessingStatus>,
    val deliverableStates: List<MediaProcessingStatus>,
    val terminalStates: List<MediaProcessingStatus>,
)

@Serializable
private data class DeletionCase(
    val httpStatus: Int,
    val response: MediaDeleteResponse,
)

@Serializable
private data class MissingObjectCase(
    val completeHttpStatus: Int,
    val completeExpectedCanonicalCode: String,
    val completeResponse: MediaApiErrorEnvelope,
    val deleteHttpStatus: Int,
    val deleteResponse: MediaDeleteResponse,
)

class M8MediaContractGoldenTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun loadFixture(): M8GoldenFixture {
        val text =
            requireNotNull(
                javaClass.classLoader?.getResource("fixtures/m8-media-contract-golden.v1.json"),
            ).readText()
        return json.decodeFromString(M8GoldenFixture.serializer(), text)
    }

    @Test
    fun `variant policy constants match M8 golden contract`() {
        val fixture = loadFixture()
        assertThat(fixture.schemaVersion).isEqualTo("1.0.0")
        assertThat(fixture.milestone).isEqualTo("M8")

        val policy = fixture.variantPolicy
        assertThat(policy.approvedVariants)
            .containsExactlyElementsIn(MediaImageVariant.entries.map { it.wireValue })
            .inOrder()
        assertThat(policy.maxDimensionPx["thumb"]).isEqualTo(MediaPolicyConstants.THUMB_MAX_DIMENSION_PX)
        assertThat(policy.maxDimensionPx["card"]).isEqualTo(MediaPolicyConstants.CARD_MAX_DIMENSION_PX)
        assertThat(policy.maxDimensionPx["detail"]).isEqualTo(MediaPolicyConstants.DETAIL_MAX_DIMENSION_PX)

        assertThat(policy.maxUploadBytes["avatar"]).isEqualTo(MediaPolicyConstants.AVATAR_MAX_BYTES)
        assertThat(policy.maxUploadBytes["venue_photo"]).isEqualTo(MediaPolicyConstants.VENUE_PHOTO_MAX_BYTES)
        assertThat(policy.maxUploadBytes["report_media"]).isEqualTo(MediaPolicyConstants.REPORT_MEDIA_MAX_BYTES)

        assertThat(policy.allowedMimeTypes).containsExactlyElementsIn(MediaPolicyConstants.ALLOWED_MIME_TYPES)
        for (purpose in MediaPurpose.entries) {
            assertThat(policy.purposeVariants[purpose.wireValue])
                .containsExactlyElementsIn(MediaPolicyConstants.allowedVariants(purpose).map { it.wireValue })
                .inOrder()
        }
    }

    @Test
    fun `upload authorization, completion, and duplicate completion golden cases decode accurately`() {
        val fixture = loadFixture()
        assertThat(fixture.cases).hasSize(11)

        val authCase =
            json.decodeFromJsonElement<UploadAuthorizationSuccessCase>(
                requireNotNull(fixture.cases["upload_authorization_success"]),
            )
        assertThat(authCase.httpStatus).isEqualTo(201)
        assertThat(authCase.request.validate()).isNull()
        assertThat(authCase.request.purpose).isEqualTo(MediaPurpose.VENUE_PHOTO)
        assertThat(authCase.response.status).isEqualTo(MediaProcessingStatus.PENDING_UPLOAD)
        assertThat(authCase.response.visibility).isEqualTo(MediaVisibility.PUBLIC)
        assertThat(authCase.response.upload.method).isEqualTo("PUT")
        assertThat(authCase.response.upload.headers["Content-Type"]).isEqualTo("image/webp")
        assertThat(MediaPolicyConstants.isSignedOrPrivateUrl(authCase.response.upload.url)).isTrue()

        val completeCase =
            json.decodeFromJsonElement<CompletionSuccessCase>(
                requireNotNull(fixture.cases["completion_success"]),
            )
        assertThat(completeCase.httpStatus).isEqualTo(200)
        assertThat(completeCase.response.status).isEqualTo(MediaProcessingStatus.READY)
        assertThat(completeCase.response.exifStripped).isTrue()
        assertThat(completeCase.response.idempotentReplay).isFalse()
        assertThat(completeCase.response.variants.pickDisplayUrl(MediaImageVariant.THUMB))
            .isEqualTo(completeCase.response.variants.thumb)
        assertThat(completeCase.response.variants.pickDisplayUrl(MediaImageVariant.CARD))
            .isEqualTo(completeCase.response.variants.card)
        assertThat(completeCase.response.variants.pickDisplayUrl(MediaImageVariant.DETAIL))
            .isEqualTo(completeCase.response.variants.detail)

        val dupCase =
            json.decodeFromJsonElement<CompletionSuccessCase>(
                requireNotNull(fixture.cases["duplicate_completion"]),
            )
        assertThat(dupCase.httpStatus).isEqualTo(200)
        assertThat(dupCase.response.idempotentReplay).isTrue()
        assertThat(dupCase.response.status).isEqualTo(MediaProcessingStatus.READY)
    }

    @Test
    fun `error, processing state, deletion, and missing object golden cases match canonical enums`() {
        val fixture = loadFixture()

        val errorCaseNames =
            listOf(
                "validation_failure",
                "ownership_failure",
                "expired_upload_authorization",
                "private_media_access_denial",
            )
        for (name in errorCaseNames) {
            val errCase = json.decodeFromJsonElement<ErrorCase>(requireNotNull(fixture.cases[name]))
            val canonical = CanonicalErrorCode.valueOf(errCase.expectedCanonicalCode)
            assertThat(errCase.response.code).isEqualTo(canonical.name)
            assertThat(errCase.response.retryable).isEqualTo(errCase.retryable)
            assertThat(errCase.response.error).isNotEmpty()
        }

        val statesCase =
            json.decodeFromJsonElement<ProcessingStatesCase>(
                requireNotNull(fixture.cases["processing_states"]),
            )
        assertThat(statesCase.allowedStates).containsExactlyElementsIn(MediaProcessingStatus.entries)
        assertThat(MediaProcessingStatus.entries.filter { it.isDeliverable })
            .containsExactlyElementsIn(statesCase.deliverableStates)
        assertThat(MediaProcessingStatus.entries.filter { it.isTerminal })
            .containsExactlyElementsIn(statesCase.terminalStates)

        val delSuccess =
            json.decodeFromJsonElement<DeletionCase>(
                requireNotNull(fixture.cases["deletion_success"]),
            )
        assertThat(delSuccess.httpStatus).isEqualTo(200)
        assertThat(delSuccess.response.deletionStatus).isEqualTo(MediaDeletionStatus.DELETED)
        assertThat(delSuccess.response.retryable).isFalse()
        assertThat(delSuccess.response.idempotentReplay).isFalse()

        val delRetry =
            json.decodeFromJsonElement<DeletionCase>(
                requireNotNull(fixture.cases["deletion_retry"]),
            )
        assertThat(delRetry.httpStatus).isEqualTo(202)
        assertThat(delRetry.response.deletionStatus).isEqualTo(MediaDeletionStatus.QUEUED)
        assertThat(delRetry.response.retryable).isTrue()

        val missingCase =
            json.decodeFromJsonElement<MissingObjectCase>(
                requireNotNull(fixture.cases["missing_object"]),
            )
        assertThat(missingCase.completeHttpStatus).isEqualTo(404)
        assertThat(CanonicalErrorCode.valueOf(missingCase.completeExpectedCanonicalCode))
            .isEqualTo(CanonicalErrorCode.NOT_FOUND)
        assertThat(missingCase.completeResponse.retryable).isFalse()
        assertThat(missingCase.deleteHttpStatus).isEqualTo(200)
        assertThat(missingCase.deleteResponse.deletionStatus).isEqualTo(MediaDeletionStatus.DELETED)
        assertThat(missingCase.deleteResponse.idempotentReplay).isTrue()
    }

    @Test
    fun `PublicVenuePhoto remains backwards compatible and prefers variant URLs when present`() {
        val legacyJson =
            """
            {
              "id": "p1",
              "media_url": "https://media.rhyvia.app/legacy.jpg",
              "photo_type": "cabinet",
              "is_cover": true,
              "created_at": "2026-12-01T10:00:00Z"
            }
            """.trimIndent()
        val legacy = json.decodeFromString(PublicVenuePhoto.serializer(), legacyJson)
        assertThat(legacy.mediaId).isNull()
        assertThat(legacy.variants).isNull()
        assertThat(legacy.displayUrl(MediaImageVariant.CARD)).isEqualTo("https://media.rhyvia.app/legacy.jpg")

        val m8Json =
            """
            {
              "id": "p2",
              "media_id": "33333333-3333-4333-8333-333333333333",
              "media_url": "https://media.rhyvia.app/src.webp",
              "variants": {
                "thumb": "https://media.rhyvia.app/thumb.webp",
                "card": "https://media.rhyvia.app/card.webp",
                "detail": "https://media.rhyvia.app/detail.webp"
              },
              "photo_type": "cabinet",
              "created_at": "2026-12-02T10:00:00Z"
            }
            """.trimIndent()
        val modern = json.decodeFromString(PublicVenuePhoto.serializer(), m8Json)
        assertThat(modern.mediaId).isEqualTo("33333333-3333-4333-8333-333333333333")
        assertThat(modern.displayUrl(MediaImageVariant.CARD)).isEqualTo("https://media.rhyvia.app/card.webp")
        assertThat(modern.displayUrl(MediaImageVariant.DETAIL)).isEqualTo("https://media.rhyvia.app/detail.webp")
    }
}
