package app.rhyvia.android.media

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.rhyvia.android.core.auth.AuthSessionCoordinator
import app.rhyvia.android.core.auth.AuthState
import app.rhyvia.android.core.model.MediaPurpose
import app.rhyvia.android.core.network.MediaRemoteDataSource
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class MediaUploadTarget(
    val purpose: MediaPurpose,
    val entityId: String? = null,
)

/**
 * Lifecycle-aware Hilt ViewModel owning [MediaUploadController] and executing
 * [MediaImagePreparer.prepareFromUri] off the main thread for venue photos and avatars.
 */
@HiltViewModel
class MediaUploadViewModel
    @Inject
    constructor(
        mediaRemote: MediaRemoteDataSource,
        private val authCoordinator: AuthSessionCoordinator,
        val imageCache: MediaImageCache,
        @ApplicationContext private val appContext: Context,
    ) : ViewModel() {
        val controller =
            MediaUploadController(
                mediaRemote = mediaRemote,
                scope = viewModelScope,
                imageCache = imageCache,
            )

        val uploadState: StateFlow<MediaUploadUiState> = controller.state

        private val _activeTarget = MutableStateFlow<MediaUploadTarget?>(null)
        val activeTarget: StateFlow<MediaUploadTarget?> = _activeTarget.asStateFlow()

        private var lastObservedUserId: String? = null

        init {
            viewModelScope.launch {
                authCoordinator.state.collect { authState ->
                    val nextUid = (authState as? AuthState.Authenticated)?.session?.userId
                    if (lastObservedUserId != null && lastObservedUserId != nextUid) {
                        controller.resetForAccountSwitch()
                        _activeTarget.value = null
                    }
                    lastObservedUserId = nextUid
                }
            }
        }

        fun uploadVenuePhotoFromUri(
            venueId: String,
            uri: Uri,
            caption: String? = null,
            photoType: String = "cabinet",
        ): Boolean {
            _activeTarget.value = MediaUploadTarget(purpose = MediaPurpose.VENUE_PHOTO, entityId = venueId)
            return startUriUpload(
                purpose = MediaPurpose.VENUE_PHOTO,
                uri = uri,
                entityId = venueId,
                caption = caption,
                photoType = photoType,
            )
        }

        fun uploadAvatarFromUri(uri: Uri): Boolean {
            _activeTarget.value = MediaUploadTarget(purpose = MediaPurpose.AVATAR)
            return startUriUpload(
                purpose = MediaPurpose.AVATAR,
                uri = uri,
                entityId = null,
                caption = null,
                photoType = null,
            )
        }

        fun retryUpload(): Boolean {
            viewModelScope.launch {
                controller.retry(authCoordinator.ensureValidSession())
            }
            return true
        }

        fun cancelUpload() {
            controller.cancel()
        }

        fun dismissUploadStatus() {
            controller.dismissResult()
        }

        private fun startUriUpload(
            purpose: MediaPurpose,
            uri: Uri,
            entityId: String?,
            caption: String?,
            photoType: String?,
        ): Boolean {
            val draft =
                MediaUploadDraft(
                    purpose = purpose,
                    bytes = ByteArray(0),
                    mimeType = "image/webp",
                    entityId = entityId,
                    caption = caption,
                    photoType = photoType,
                )
            viewModelScope.launch {
                val validSession = authCoordinator.ensureValidSession()
                controller.startUpload(
                    session = validSession,
                    draft = draft,
                    preparePayload = {
                        withContext(Dispatchers.IO) {
                            MediaImagePreparer.prepareFromUri(
                                contentResolver = appContext.contentResolver,
                                uri = uri,
                                purpose = purpose,
                            )
                        }
                    },
                )
            }
            return true
        }
    }
