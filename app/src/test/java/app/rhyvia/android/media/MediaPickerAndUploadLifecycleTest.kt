package app.rhyvia.android.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.rhyvia.android.core.designsystem.theme.RhyviaTheme
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.MediaCompleteUploadResponse
import app.rhyvia.android.core.model.MediaProcessingStatus
import app.rhyvia.android.core.model.MediaPurpose
import app.rhyvia.android.core.model.MediaVisibility
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp")
class MediaPickerAndUploadLifecycleTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `gallery renders picker trigger when empty and handles in-flight cancel state`() {
        var uploadState by mutableStateOf<MediaUploadUiState>(MediaUploadUiState.Idle)
        var cancelled = false

        composeRule.setContent {
            RhyviaTheme {
                VenuePhotoGallerySection(
                    photos = emptyList(),
                    uploadState = uploadState,
                    uploadCallbacks =
                        MediaUploadCallbacks(
                            onSelectPhotoUri = {},
                            onCancelUpload = { cancelled = true },
                        ),
                )
            }
        }

        composeRule.onNodeWithText("Venue Photos (0)").assertIsDisplayed()
        composeRule.onNodeWithText("Add Photo", substring = true).assertIsDisplayed().assertIsEnabled()

        uploadState = MediaUploadUiState.Uploading(percent = 42)
        composeRule.onNodeWithText("Uploading photo (42%)...").assertIsDisplayed()
        composeRule.onNodeWithText("Add Photo", substring = true).assertIsNotEnabled()
        composeRule.onNodeWithText("Cancel").performClick()
        assertThat(cancelled).isTrue()
    }

    @Test
    fun `gallery status card exposes retry on retryable error and dismiss on terminal states`() {
        var uploadState by mutableStateOf<MediaUploadUiState>(
            MediaUploadUiState.Failed(
                error = AppError(CanonicalErrorCode.UNAVAILABLE, "Upload timed out", retryable = true),
                retryable = true,
            ),
        )
        var retried = false
        var dismissed = false

        composeRule.setContent {
            RhyviaTheme {
                VenuePhotoGallerySection(
                    photos = emptyList(),
                    uploadState = uploadState,
                    uploadCallbacks =
                        MediaUploadCallbacks(
                            onSelectPhotoUri = {},
                            onRetryUpload = { retried = true },
                            onDismissStatus = { dismissed = true },
                        ),
                )
            }
        }

        composeRule.onNodeWithText("Upload timed out").assertIsDisplayed()
        composeRule.onNodeWithText("Retry Upload").performClick()
        assertThat(retried).isTrue()
        composeRule.onNodeWithText("Dismiss").performClick()
        assertThat(dismissed).isTrue()

        dismissed = false
        uploadState = MediaUploadUiState.Succeeded(sampleCompletedUpload())
        composeRule.onNodeWithText("Photo uploaded").assertIsDisplayed()
        composeRule.onNodeWithText("Dismiss").performClick()
        assertThat(dismissed).isTrue()
    }

    private fun sampleCompletedUpload(): MediaCompleteUploadResponse =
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
        )
}
