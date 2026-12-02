package app.rhyvia.android.venue

import android.net.Uri
import app.rhyvia.android.media.MediaImageCache
import app.rhyvia.android.media.MediaUploadUiState

data class VenuePhotoUploadHost(
    val imageCache: MediaImageCache? = null,
    val uploadState: MediaUploadUiState = MediaUploadUiState.Idle,
    val onSelectPhotoUri: (venueId: String, uri: Uri) -> Unit,
    val onRetryUpload: () -> Unit = {},
    val onCancelUpload: () -> Unit = {},
    val onDismissStatus: () -> Unit = {},
)
