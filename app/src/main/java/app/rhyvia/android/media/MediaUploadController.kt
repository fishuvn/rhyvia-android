package app.rhyvia.android.media

import app.rhyvia.android.core.auth.StoredAuthSession
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.MediaCompleteUploadRequest
import app.rhyvia.android.core.model.MediaCompleteUploadResponse
import app.rhyvia.android.core.model.MediaPurpose
import app.rhyvia.android.core.model.MediaUploadAuthorizationRequest
import app.rhyvia.android.core.model.UuidValidator
import app.rhyvia.android.core.network.ApiOutcome
import app.rhyvia.android.core.network.MediaRemoteDataSource
import app.rhyvia.android.core.network.MediaUploadPipelineStage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

sealed interface MediaUploadUiState {
    data object Idle : MediaUploadUiState

    data object Preparing : MediaUploadUiState

    data object Authorizing : MediaUploadUiState

    data class Uploading(
        val percent: Int,
    ) : MediaUploadUiState

    data object Finalizing : MediaUploadUiState

    data class Succeeded(
        val response: MediaCompleteUploadResponse,
    ) : MediaUploadUiState

    data class Failed(
        val error: AppError,
        val retryable: Boolean,
    ) : MediaUploadUiState
}

@Suppress("LongParameterList")
class MediaUploadDraft(
    val purpose: MediaPurpose,
    val bytes: ByteArray,
    val mimeType: String,
    val entityId: String? = null,
    val caption: String? = null,
    val photoType: String? = null,
    val cabinetId: String? = null,
    val clientRequestId: String = UuidValidator.newId(),
) {
    fun withClientRequestId(newId: String): MediaUploadDraft =
        MediaUploadDraft(
            purpose = purpose,
            bytes = bytes,
            mimeType = mimeType,
            entityId = entityId,
            caption = caption,
            photoType = photoType,
            cabinetId = cabinetId,
            clientRequestId = newId,
        )
}

/**
 * Compose-compatible upload state machine with duplicate-submission locking,
 * cancellation safety, idempotent retries (rotating `clientRequestId` on `UPLOAD_EXPIRED`),
 * and account-switch cleanup.
 */
class MediaUploadController(
    private val mediaRemote: MediaRemoteDataSource,
    private val scope: CoroutineScope,
    private val imageCache: MediaImageCache? = null,
    private val clockEpochSec: () -> Long = { System.currentTimeMillis() / 1000L },
    private val idGenerator: () -> String = { UuidValidator.newId() },
) {
    private val _state = MutableStateFlow<MediaUploadUiState>(MediaUploadUiState.Idle)
    val state: StateFlow<MediaUploadUiState> = _state.asStateFlow()

    private val inFlight = AtomicBoolean(false)
    private val generation = AtomicLong(0L)
    private var activeJob: Job? = null
    private var lastDraft: MediaUploadDraft? = null
    private var lastPreparer: (suspend () -> ApiOutcome<PreparedMediaPayload>)? = null
    private var activeUserId: String? = null

    val lastClientRequestId: String?
        get() = lastDraft?.clientRequestId

    fun startUpload(
        session: StoredAuthSession?,
        draft: MediaUploadDraft,
        preparePayload: (suspend () -> ApiOutcome<PreparedMediaPayload>)? = null,
    ): Boolean {
        val preflightError = validatePreflight(session, draft)
        if (preflightError != null) {
            if (inFlight.get()) return false
            _state.value = MediaUploadUiState.Failed(preflightError, retryable = preflightError.retryable)
            return false
        }
        if (!inFlight.compareAndSet(false, true)) {
            return false
        }
        val activeSession = requireNotNull(session)
        if (activeUserId != null && activeUserId != activeSession.userId) {
            imageCache?.clearAll()
        }
        activeUserId = activeSession.userId
        lastDraft = draft
        lastPreparer = preparePayload
        val runToken = generation.incrementAndGet()
        activeJob =
            scope.launch {
                runUploadJob(
                    runToken = runToken,
                    accessToken = activeSession.accessToken,
                    draft = draft,
                    preparePayload = preparePayload,
                )
            }
        return true
    }

    fun retry(session: StoredAuthSession?): Boolean {
        val currentState = _state.value
        val previousDraft = lastDraft ?: return false
        if (currentState !is MediaUploadUiState.Failed || !currentState.retryable) {
            return false
        }
        val nextDraft =
            if (currentState.error.code == CanonicalErrorCode.UPLOAD_EXPIRED) {
                previousDraft.withClientRequestId(idGenerator())
            } else {
                previousDraft
            }
        return startUpload(session = session, draft = nextDraft, preparePayload = lastPreparer)
    }

    fun cancel() {
        generation.incrementAndGet()
        activeJob?.cancel()
        activeJob = null
        inFlight.set(false)
        _state.value = MediaUploadUiState.Idle
    }

    fun dismissResult() {
        if (inFlight.get()) return
        val current = _state.value
        if (current is MediaUploadUiState.Succeeded || current is MediaUploadUiState.Failed) {
            _state.value = MediaUploadUiState.Idle
        }
    }

    fun resetForAccountSwitch() {
        generation.incrementAndGet()
        activeJob?.cancel()
        activeJob = null
        inFlight.set(false)
        lastDraft = null
        lastPreparer = null
        activeUserId = null
        imageCache?.clearAll()
        _state.value = MediaUploadUiState.Idle
    }

    private suspend fun runUploadJob(
        runToken: Long,
        accessToken: String,
        draft: MediaUploadDraft,
        preparePayload: (suspend () -> ApiOutcome<PreparedMediaPayload>)?,
    ) {
        try {
            _state.value = MediaUploadUiState.Preparing
            val prepared = resolvePreparedBytes(draft, preparePayload)
            if (prepared is ApiOutcome.Failure) {
                publishIfCurrent(runToken, MediaUploadUiState.Failed(prepared.error, prepared.error.retryable))
                return
            }
            val payload = (prepared as ApiOutcome.Success).data
            val authReq =
                MediaUploadAuthorizationRequest(
                    purpose = draft.purpose,
                    mimeType = payload.mimeType,
                    byteSize = payload.bytes.size.toLong(),
                    clientRequestId = draft.clientRequestId,
                    entityId = draft.entityId,
                )
            val completeReq =
                MediaCompleteUploadRequest(
                    clientRequestId = draft.clientRequestId,
                    caption = draft.caption,
                    photoType = draft.photoType,
                    cabinetId = draft.cabinetId,
                )
            val outcome =
                mediaRemote.uploadMediaPipeline(
                    accessToken = accessToken,
                    authorizationRequest = authReq,
                    bytes = payload.bytes,
                    completeRequest = completeReq,
                    onStageChanged = { stage -> publishStage(runToken, stage) },
                    onProgressPercent = { pct -> publishIfCurrent(runToken, MediaUploadUiState.Uploading(pct)) },
                )
            handlePipelineOutcome(runToken, draft, outcome)
        } catch (ce: CancellationException) {
            if (generation.get() == runToken) {
                _state.value = MediaUploadUiState.Idle
            }
            throw ce
        } finally {
            if (generation.get() == runToken) {
                inFlight.set(false)
                activeJob = null
            }
        }
    }

    private suspend fun resolvePreparedBytes(
        draft: MediaUploadDraft,
        preparePayload: (suspend () -> ApiOutcome<PreparedMediaPayload>)?,
    ): ApiOutcome<PreparedMediaPayload> {
        if (preparePayload != null) {
            return preparePayload()
        }
        val err = MediaImagePreparer.validatePreparedPayload(draft.bytes, draft.mimeType, draft.purpose)
        return if (err != null) {
            ApiOutcome.Failure(err)
        } else {
            ApiOutcome.Success(
                PreparedMediaPayload(
                    bytes = draft.bytes,
                    mimeType = draft.mimeType,
                    width = 0,
                    height = 0,
                    exifStripped = true,
                ),
            )
        }
    }

    private fun handlePipelineOutcome(
        runToken: Long,
        draft: MediaUploadDraft,
        outcome: ApiOutcome<MediaCompleteUploadResponse>,
    ) {
        when (outcome) {
            is ApiOutcome.Success -> {
                imageCache?.invalidate(outcome.data.mediaId)
                draft.entityId?.let { imageCache?.invalidate(it) }
                publishIfCurrent(runToken, MediaUploadUiState.Succeeded(outcome.data))
            }
            is ApiOutcome.Failure -> {
                publishIfCurrent(
                    runToken,
                    MediaUploadUiState.Failed(outcome.error, retryable = outcome.error.retryable),
                )
            }
        }
    }

    private fun publishStage(
        runToken: Long,
        stage: MediaUploadPipelineStage,
    ) {
        val next =
            when (stage) {
                MediaUploadPipelineStage.AUTHORIZING -> MediaUploadUiState.Authorizing
                MediaUploadPipelineStage.UPLOADING -> MediaUploadUiState.Uploading(percent = 0)
                MediaUploadPipelineStage.FINALIZING -> MediaUploadUiState.Finalizing
            }
        publishIfCurrent(runToken, next)
    }

    private fun publishIfCurrent(
        runToken: Long,
        nextState: MediaUploadUiState,
    ) {
        if (generation.get() == runToken) {
            _state.value = nextState
        }
    }

    private fun validatePreflight(
        session: StoredAuthSession?,
        draft: MediaUploadDraft,
    ): AppError? {
        val validSession = session?.takeIf { !it.isExpired(clockEpochSec()) && it.accessToken.isNotBlank() }
        return when {
            validSession == null ->
                AppError(CanonicalErrorCode.UNAUTHENTICATED, "Sign in to upload media.", false)
            draft.purpose == MediaPurpose.REPORT_MEDIA ->
                AppError(
                    CanonicalErrorCode.VALIDATION_ERROR,
                    "Problem report media attachments are not supported on Android.",
                    false,
                )
            !UuidValidator.isValid(draft.clientRequestId) ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Invalid client request ID.", false)
            else -> null
        }
    }
}
