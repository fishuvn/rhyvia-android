package app.rhyvia.android.media

import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthTokenRefresher
import app.rhyvia.android.core.auth.LocalCacheWiper
import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.MediaCompleteUploadRequest
import app.rhyvia.android.core.model.MediaCompleteUploadResponse
import app.rhyvia.android.core.model.MediaDeleteResponse
import app.rhyvia.android.core.model.MediaImageVariant
import app.rhyvia.android.core.model.MediaProcessingStatus
import app.rhyvia.android.core.model.MediaPurpose
import app.rhyvia.android.core.model.MediaResolvedUrlResponse
import app.rhyvia.android.core.model.MediaUploadAuthorizationRequest
import app.rhyvia.android.core.model.MediaUploadAuthorizationResponse
import app.rhyvia.android.core.model.MediaUploadGrant
import app.rhyvia.android.core.model.MediaVariantMap
import app.rhyvia.android.core.model.MediaVisibility
import app.rhyvia.android.core.model.PublicVenuePhoto
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.MediaRemoteDataSource
import app.rhyvia.android.core.network.MediaUploadPipelineStage
import app.rhyvia.android.core.testing.InMemorySessionStorage
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

private class FakeMediaRemoteDataSource : MediaRemoteDataSource {
    val capturedClientRequestIds = mutableListOf<String>()
    var pipelineInvocations = 0
    var gate: CompletableDeferred<Unit>? = null
    var nextOutcome: ApiOutcome<MediaCompleteUploadResponse> = ApiOutcome.Success(defaultCompleteResponse())

    override suspend fun authorizeUpload(
        accessToken: String,
        request: MediaUploadAuthorizationRequest,
    ): ApiOutcome<MediaUploadAuthorizationResponse> = error("Unused in controller pipeline tests")

    override suspend fun uploadBytesToPresignedUrl(
        grant: MediaUploadGrant,
        bytes: ByteArray,
        contentType: String,
        onProgressPercent: ((Int) -> Unit)?,
    ): ApiOutcome<Unit> = error("Unused in controller pipeline tests")

    override suspend fun completeUpload(
        accessToken: String,
        mediaId: String,
        request: MediaCompleteUploadRequest,
    ): ApiOutcome<MediaCompleteUploadResponse> = error("Unused in controller pipeline tests")

    override suspend fun resolveMediaUrl(
        accessToken: String?,
        mediaId: String,
        variant: MediaImageVariant,
    ): ApiOutcome<MediaResolvedUrlResponse> = error("Unused in controller pipeline tests")

    override suspend fun deleteMedia(
        accessToken: String,
        mediaId: String,
    ): ApiOutcome<MediaDeleteResponse> = error("Unused in controller pipeline tests")

    @Suppress("LongParameterList")
    override suspend fun uploadMediaPipeline(
        accessToken: String,
        authorizationRequest: MediaUploadAuthorizationRequest,
        bytes: ByteArray,
        completeRequest: MediaCompleteUploadRequest,
        onStageChanged: ((MediaUploadPipelineStage) -> Unit)?,
        onProgressPercent: ((Int) -> Unit)?,
    ): ApiOutcome<MediaCompleteUploadResponse> {
        pipelineInvocations++
        capturedClientRequestIds += authorizationRequest.clientRequestId
        onStageChanged?.invoke(MediaUploadPipelineStage.AUTHORIZING)
        onStageChanged?.invoke(MediaUploadPipelineStage.UPLOADING)
        onProgressPercent?.invoke(45)
        gate?.await()
        onProgressPercent?.invoke(100)
        onStageChanged?.invoke(MediaUploadPipelineStage.FINALIZING)
        return nextOutcome
    }

    companion object {
        fun defaultCompleteResponse(): MediaCompleteUploadResponse =
            MediaCompleteUploadResponse(
                mediaId = "33333333-3333-4333-8333-333333333333",
                status = MediaProcessingStatus.READY,
                visibility = MediaVisibility.PUBLIC,
                purpose = MediaPurpose.VENUE_PHOTO,
                mimeType = "image/webp",
                byteSize = 1024,
                width = 1600,
                height = 1200,
                exifStripped = true,
                canonicalUrl = "https://media-staging.rhyvia.app/src.webp",
                variants =
                    MediaVariantMap(
                        thumb = "https://media-staging.rhyvia.app/thumb.webp",
                        card = "https://media-staging.rhyvia.app/card.webp",
                        detail = "https://media-staging.rhyvia.app/detail.webp",
                    ),
                idempotentReplay = false,
            )
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MediaUploadAndCacheTest {
    private val userA =
        StoredAuthSession(
            userId = "11111111-1111-4111-8111-111111111111",
            accessToken = "jwt-user-a",
            refreshToken = "ref-a",
            expiresAtEpochSec = 2_000_000L,
        )
    private val userB =
        StoredAuthSession(
            userId = "22222222-2222-4222-8222-222222222222",
            accessToken = "jwt-user-b",
            refreshToken = "ref-b",
            expiresAtEpochSec = 2_000_000L,
        )

    @Test
    fun `upload controller enforces duplicate-submit guard, reports progress, and supports cancel`() =
        runTest {
            val remote = FakeMediaRemoteDataSource()
            val gate = CompletableDeferred<Unit>()
            remote.gate = gate
            val cache = MediaImageCache()
            cache.put(
                cacheKey = "33333333-3333-4333-8333-333333333333",
                variant = MediaImageVariant.CARD,
                visibility = MediaVisibility.PUBLIC,
                sourceUrl = "https://media-staging.rhyvia.app/card.webp",
                bytes = byteArrayOf(9, 8, 7),
            )

            val controller =
                MediaUploadController(
                    mediaRemote = remote,
                    scope = this,
                    imageCache = cache,
                    clockEpochSec = { 1_000_000L },
                )
            val draft =
                MediaUploadDraft(
                    purpose = MediaPurpose.VENUE_PHOTO,
                    bytes = byteArrayOf(1, 2, 3, 4),
                    mimeType = "image/webp",
                    entityId = "22222222-2222-4222-8222-222222222222",
                    clientRequestId = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
                )

            assertThat(controller.startUpload(userA, draft)).isTrue()
            testScheduler.runCurrent()
            assertThat(controller.state.value).isEqualTo(MediaUploadUiState.Uploading(45))

            // Duplicate submission while upload is in-flight is ignored
            assertThat(controller.startUpload(userA, draft)).isFalse()
            assertThat(remote.pipelineInvocations).isEqualTo(1)

            // Cancel resets state to Idle
            controller.cancel()
            assertThat(controller.state.value).isEqualTo(MediaUploadUiState.Idle)

            // Re-submitting after cancel succeeds and invalidates cached media key
            remote.gate = null
            assertThat(controller.startUpload(userA, draft)).isTrue()
            advanceUntilIdle()
            assertThat(controller.state.value).isInstanceOf(MediaUploadUiState.Succeeded::class.java)
            assertThat(cache.get("33333333-3333-4333-8333-333333333333", MediaImageVariant.CARD)).isNull()

            // Dismiss resets terminal state back to Idle
            controller.dismissResult()
            assertThat(controller.state.value).isEqualTo(MediaUploadUiState.Idle)
        }

    @Test
    fun `retry preserves clientRequestId on transient errors and rotates on UPLOAD_EXPIRED`() =
        runTest {
            val remote = FakeMediaRemoteDataSource()
            val generatedIds = ArrayDeque(listOf("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"))
            val controller =
                MediaUploadController(
                    mediaRemote = remote,
                    scope = this,
                    clockEpochSec = { 1_000_000L },
                    idGenerator = { generatedIds.removeFirst() },
                )
            val initialKey = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"
            val draft =
                MediaUploadDraft(
                    purpose = MediaPurpose.AVATAR,
                    bytes = byteArrayOf(1, 2, 3),
                    mimeType = "image/jpeg",
                    clientRequestId = initialKey,
                )

            // Transient failure -> retry preserves clientRequestId
            remote.nextOutcome =
                ApiOutcome.Failure(AppError(CanonicalErrorCode.UNAVAILABLE, "Timeout", retryable = true))
            assertThat(controller.startUpload(userA, draft)).isTrue()
            advanceUntilIdle()
            val firstFail = controller.state.value as MediaUploadUiState.Failed
            assertThat(firstFail.retryable).isTrue()

            // UPLOAD_EXPIRED on retry -> next retry rotates clientRequestId
            remote.nextOutcome =
                ApiOutcome.Failure(AppError(CanonicalErrorCode.UPLOAD_EXPIRED, "Expired", retryable = true))
            assertThat(controller.retry(userA)).isTrue()
            advanceUntilIdle()

            remote.nextOutcome = ApiOutcome.Success(FakeMediaRemoteDataSource.defaultCompleteResponse())
            assertThat(controller.retry(userA)).isTrue()
            advanceUntilIdle()

            assertThat(controller.state.value).isInstanceOf(MediaUploadUiState.Succeeded::class.java)
            assertThat(remote.capturedClientRequestIds)
                .containsExactly(
                    initialKey,
                    initialKey,
                    "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb",
                ).inOrder()
        }

    @Test
    fun `upload controller blocks problem report attachments and clears cache on account switch`() =
        runTest {
            val remote = FakeMediaRemoteDataSource()
            val cache = MediaImageCache()
            cache.put(
                cacheKey = "avatar-1",
                variant = MediaImageVariant.THUMB,
                visibility = MediaVisibility.PUBLIC,
                sourceUrl = "https://media-staging.rhyvia.app/thumb.webp",
                bytes = byteArrayOf(1, 2, 3),
            )
            val controller =
                MediaUploadController(
                    mediaRemote = remote,
                    scope = this,
                    imageCache = cache,
                    clockEpochSec = { 1_000_000L },
                )

            val reportDraft =
                MediaUploadDraft(
                    purpose = MediaPurpose.REPORT_MEDIA,
                    bytes = byteArrayOf(1, 2, 3),
                    mimeType = "image/jpeg",
                )
            assertThat(controller.startUpload(userA, reportDraft)).isFalse()
            val failed = controller.state.value as MediaUploadUiState.Failed
            assertThat(failed.error.code).isEqualTo(CanonicalErrorCode.VALIDATION_ERROR)
            assertThat(failed.retryable).isFalse()
            assertThat(remote.pipelineInvocations).isEqualTo(0)

            controller.resetForAccountSwitch()
            assertThat(controller.state.value).isEqualTo(MediaUploadUiState.Idle)
            assertThat(cache.entryCount()).isEqualTo(0)
        }

    @Test
    fun `MediaImageCache excludes private and signed URLs, evicts LRU, and supports invalidate and clearAll`() {
        val cache = MediaImageCache(maxBytes = 10, maxEntries = 2, clockEpochMs = { 1_000L })

        // Private media is explicitly refused
        assertThat(
            cache.put(
                cacheKey = "priv-1",
                variant = MediaImageVariant.DETAIL,
                visibility = MediaVisibility.PRIVATE,
                sourceUrl = "https://media-staging.rhyvia.app/private/1.webp",
                bytes = byteArrayOf(1, 2),
            ),
        ).isFalse()

        // Signed R2 URLs are refused even if marked PUBLIC
        assertThat(
            cache.put(
                cacheKey = "signed-1",
                variant = MediaImageVariant.DETAIL,
                visibility = MediaVisibility.PUBLIC,
                sourceUrl = "https://acct.r2.cloudflarestorage.com/obj.webp?X-Amz-Signature=abc123",
                bytes = byteArrayOf(1, 2),
            ),
        ).isFalse()
        assertThat(
            cache.put(
                cacheKey = "signed-2",
                variant = MediaImageVariant.CARD,
                visibility = MediaVisibility.PUBLIC,
                sourceUrl = "https://media-staging.rhyvia.app/m/obj.webp?token=secret",
                bytes = byteArrayOf(1, 2),
            ),
        ).isFalse()
        assertThat(cache.entryCount()).isEqualTo(0)

        // Public media caches cleanly and respects LRU eviction
        val pubUrl1 = "https://media.rhyvia.app/1.webp"
        val pubUrl2 = "https://media.rhyvia.app/2.webp"
        val pubUrl3 = "https://media.rhyvia.app/3.webp"
        assertThat(cache.put("k1", MediaImageVariant.CARD, MediaVisibility.PUBLIC, pubUrl1, ByteArray(4))).isTrue()
        assertThat(cache.put("k2", MediaImageVariant.CARD, MediaVisibility.PUBLIC, pubUrl2, ByteArray(4))).isTrue()
        // Touch k1 so k2 becomes least-recently-used
        assertThat(cache.get("k1", MediaImageVariant.CARD)).isNotNull()
        assertThat(cache.put("k3", MediaImageVariant.CARD, MediaVisibility.PUBLIC, pubUrl3, ByteArray(4))).isTrue()
        assertThat(cache.get("k2", MediaImageVariant.CARD)).isNull()
        assertThat(cache.get("k1", MediaImageVariant.CARD)).isNotNull()
        assertThat(cache.get("k3", MediaImageVariant.CARD)).isNotNull()

        cache.invalidate("k1")
        assertThat(cache.get("k1", MediaImageVariant.CARD)).isNull()
        assertThat(cache.entryCount()).isEqualTo(1)

        cache.clearAll()
        assertThat(cache.entryCount()).isEqualTo(0)
        assertThat(cache.currentByteSize()).isEqualTo(0)
    }

    @Test
    fun `AuthSessionCoordinator clears MediaImageCache on account switch and sign-out`() =
        runTest {
            val cache = MediaImageCache()
            val coordinator =
                AuthSessionCoordinator(
                    storage = InMemorySessionStorage(),
                    refresher =
                        object : AuthTokenRefresher {
                            override suspend fun refresh(refreshToken: String): StoredAuthSession? = null
                        },
                    cacheWiper =
                        object : LocalCacheWiper {
                            override suspend fun wipeAccountScopedCaches() {
                                cache.clearAll()
                            }
                        },
                    clockEpochSec = { 1_000_000L },
                )

            coordinator.onSessionEstablished(userA)
            cache.put(
                cacheKey = "user-a-avatar",
                variant = MediaImageVariant.THUMB,
                visibility = MediaVisibility.PUBLIC,
                sourceUrl = "https://media.rhyvia.app/a.webp",
                bytes = byteArrayOf(1, 2, 3),
            )
            assertThat(cache.entryCount()).isEqualTo(1)

            // Account switch User A -> User B clears cache
            coordinator.onSessionEstablished(userB)
            assertThat(cache.entryCount()).isEqualTo(0)

            // Sign-out clears cache
            cache.put(
                cacheKey = "user-b-avatar",
                variant = MediaImageVariant.THUMB,
                visibility = MediaVisibility.PUBLIC,
                sourceUrl = "https://media.rhyvia.app/b.webp",
                bytes = byteArrayOf(4, 5, 6),
            )
            coordinator.signOutLocally()
            assertThat(cache.entryCount()).isEqualTo(0)
        }

    @Test
    fun `MediaImagePreparer math and VenuePhotoVariantSelector enforce policy bounds`() {
        assertThat(MediaImagePreparer.calculateInSampleSize(4000, 3000, 1600)).isEqualTo(2)
        assertThat(MediaImagePreparer.calculateInSampleSize(1200, 900, 1600)).isEqualTo(1)

        assertThat(MediaImagePreparer.calculateTargetDimensions(4000, 3000, 1600))
            .isEqualTo(ImageBounds(1600, 1200))
        assertThat(MediaImagePreparer.calculateTargetDimensions(1200, 900, 640))
            .isEqualTo(ImageBounds(640, 480))
        // Never upscales small images
        assertThat(MediaImagePreparer.calculateTargetDimensions(300, 200, 1600))
            .isEqualTo(ImageBounds(300, 200))

        // Decompression bomb limits
        assertThat(MediaImagePreparer.validateRawImageInput(1000L, 9000, 1000, MediaPurpose.VENUE_PHOTO))
            .isNotNull()
        assertThat(MediaImagePreparer.validateRawImageInput(1000L, 6000, 5000, MediaPurpose.VENUE_PHOTO))
            .isNotNull()

        val photo =
            PublicVenuePhoto(
                id = "photo-1",
                mediaId = "33333333-3333-4333-8333-333333333333",
                mediaUrl = "https://media.rhyvia.app/src.webp",
                variants =
                    MediaVariantMap(
                        thumb = "https://media.rhyvia.app/thumb.webp",
                        card = "https://media.rhyvia.app/card.webp",
                        detail = "https://media.rhyvia.app/detail.webp",
                    ),
                photoType = "cabinet",
                createdAt = "2026-12-02T10:00:00Z",
            )
        assertThat(VenuePhotoVariantSelector.selectStripUrl(photo)).isEqualTo("https://media.rhyvia.app/card.webp")
        assertThat(VenuePhotoVariantSelector.selectPreviewUrl(photo)).isEqualTo("https://media.rhyvia.app/detail.webp")
    }
}
