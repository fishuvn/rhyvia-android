package app.rhyvia.android.media

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddAPhoto
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Photo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.rhyvia.android.core.designsystem.components.StatusPill
import app.rhyvia.android.core.designsystem.components.StatusTone
import app.rhyvia.android.core.model.MediaImageVariant
import app.rhyvia.android.core.model.MediaPolicyConstants
import app.rhyvia.android.core.model.MediaVisibility
import app.rhyvia.android.core.model.PublicVenuePhoto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI

/**
 * Pure variant-selection rules for public venue photo surfaces.
 *
 * - List strips strictly request `CARD` (640px) and never full-res `DETAIL` when `CARD` exists.
 * - Full-screen preview strictly requests `DETAIL` (1600px).
 * - Never handles private report attachments.
 */
object VenuePhotoVariantSelector {
    fun selectStripUrl(photo: PublicVenuePhoto): String? = photo.displayUrl(MediaImageVariant.CARD)

    fun selectPreviewUrl(photo: PublicVenuePhoto): String? = photo.displayUrl(MediaImageVariant.DETAIL)

    fun cacheKeyFor(photo: PublicVenuePhoto): String = photo.mediaId?.takeIf { it.isNotBlank() } ?: photo.id
}

sealed interface VenuePhotoLoadState {
    data object Missing : VenuePhotoLoadState

    data object Loading : VenuePhotoLoadState

    data class Loaded(
        val bitmap: ImageBitmap,
    ) : VenuePhotoLoadState

    data class Failed(
        val message: String,
    ) : VenuePhotoLoadState
}

data class MediaUploadCallbacks(
    val onSelectPhotoUri: (Uri) -> Unit,
    val onRetryUpload: () -> Unit = {},
    val onCancelUpload: () -> Unit = {},
    val onDismissStatus: () -> Unit = {},
)

internal fun MediaUploadUiState.isInFlight(): Boolean =
    this is MediaUploadUiState.Preparing ||
        this is MediaUploadUiState.Authorizing ||
        this is MediaUploadUiState.Uploading ||
        this is MediaUploadUiState.Finalizing

@Composable
fun VenuePhotoGallerySection(
    photos: List<PublicVenuePhoto>,
    modifier: Modifier = Modifier,
    imageCache: MediaImageCache? = null,
    uploadState: MediaUploadUiState = MediaUploadUiState.Idle,
    uploadCallbacks: MediaUploadCallbacks? = null,
) {
    if (photos.isEmpty() && uploadCallbacks == null) return

    var previewPhoto by remember { mutableStateOf<PublicVenuePhoto?>(null) }
    val photoPickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                uploadCallbacks?.onSelectPhotoUri?.invoke(uri)
            }
        }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        VenuePhotoGalleryHeader(
            photoCount = photos.size,
            uploadInFlight = uploadState.isInFlight(),
            showAddPhoto = uploadCallbacks != null,
            onAddPhotoClick = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                )
            },
        )
        if (uploadState != MediaUploadUiState.Idle && uploadCallbacks != null) {
            MediaUploadStatusCard(
                state = uploadState,
                onRetry = uploadCallbacks.onRetryUpload,
                onCancel = uploadCallbacks.onCancelUpload,
                onDismiss = uploadCallbacks.onDismissStatus,
            )
        }
        VenuePhotoStripList(
            photos = photos,
            imageCache = imageCache,
            onSelectPhoto = { previewPhoto = it },
        )
    }

    previewPhoto?.let { activePreview ->
        VenuePhotoDetailPreviewDialog(
            photo = activePreview,
            imageCache = imageCache,
            onDismiss = { previewPhoto = null },
        )
    }
}

@Composable
private fun VenuePhotoStripList(
    photos: List<PublicVenuePhoto>,
    imageCache: MediaImageCache?,
    onSelectPhoto: (PublicVenuePhoto) -> Unit,
) {
    if (photos.isEmpty()) {
        Text(
            text = "No venue photos yet. Add a cabinet or arcade entrance photo.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            items(photos, key = { it.id }) { photo ->
                VenuePhotoStripTile(
                    photo = photo,
                    imageCache = imageCache,
                    onClick = { onSelectPhoto(photo) },
                )
            }
        }
    }
}

@Composable
private fun VenuePhotoGalleryHeader(
    photoCount: Int,
    uploadInFlight: Boolean,
    showAddPhoto: Boolean,
    onAddPhotoClick: () -> Unit,
) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "Venue Photos ($photoCount)",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        if (showAddPhoto) {
            OutlinedButton(
                onClick = onAddPhotoClick,
                enabled = !uploadInFlight,
                modifier = Modifier.heightIn(min = 44.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.AddAPhoto,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(" Add Photo")
            }
        }
    }
}

@Composable
fun MediaUploadStatusCard(
    state: MediaUploadUiState,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        MediaUploadUiState.Idle -> Unit
        MediaUploadUiState.Preparing ->
            MediaUploadInFlightRow("Preparing photo (resizing & stripping EXIF)...", onCancel, modifier)
        MediaUploadUiState.Authorizing ->
            MediaUploadInFlightRow("Authorizing upload...", onCancel, modifier)
        is MediaUploadUiState.Uploading ->
            MediaUploadInFlightRow("Uploading photo (${state.percent}%)...", onCancel, modifier)
        MediaUploadUiState.Finalizing ->
            MediaUploadInFlightRow("Finalizing photo...", onCancel, modifier)
        is MediaUploadUiState.Succeeded ->
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
                modifier = modifier.fillMaxWidth(),
            ) {
                StatusPill(label = "Photo uploaded", tone = StatusTone.HEALTHY, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Dismiss") }
            }
        is MediaUploadUiState.Failed ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = modifier.fillMaxWidth()) {
                StatusPill(label = state.error.message, tone = StatusTone.CRITICAL)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.retryable) {
                        OutlinedButton(onClick = onRetry, modifier = Modifier.heightIn(min = 40.dp)) {
                            Text("Retry Upload")
                        }
                    }
                    TextButton(onClick = onDismiss) { Text("Dismiss") }
                }
            }
    }
}

@Composable
private fun MediaUploadInFlightRow(
    message: String,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth(),
    ) {
        CircularProgressIndicator(modifier = Modifier.size(18.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

@Composable
private fun VenuePhotoStripTile(
    photo: PublicVenuePhoto,
    imageCache: MediaImageCache?,
    onClick: () -> Unit,
) {
    val stripUrl = remember(photo) { VenuePhotoVariantSelector.selectStripUrl(photo) }
    val cacheKey = remember(photo) { VenuePhotoVariantSelector.cacheKeyFor(photo) }
    var retryTick by remember(photo.id) { mutableIntStateOf(0) }
    val loadState =
        rememberVenuePhotoState(
            cacheKey = cacheKey,
            url = stripUrl,
            variant = MediaImageVariant.CARD,
            imageCache = imageCache,
            retryTick = retryTick,
        )
    val label = photo.caption?.takeIf { it.isNotBlank() } ?: "Venue ${photo.photoType} photo"

    Surface(
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier =
            Modifier
                .width(156.dp)
                .height(120.dp)
                .clickable(onClick = onClick)
                .semantics { contentDescription = "Open photo preview: $label" },
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            VenuePhotoContentBox(
                loadState = loadState,
                contentDescription = label,
                onRetry = { retryTick++ },
            )
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                shape = RoundedCornerShape(topEnd = 6.dp),
                modifier = Modifier.align(Alignment.BottomStart),
            ) {
                Text(
                    text = if (photo.isCover) "Cover · ${photo.photoType}" else photo.photoType,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun VenuePhotoDetailPreviewDialog(
    photo: PublicVenuePhoto,
    imageCache: MediaImageCache?,
    onDismiss: () -> Unit,
) {
    val detailUrl = remember(photo) { VenuePhotoVariantSelector.selectPreviewUrl(photo) }
    val cacheKey = remember(photo) { VenuePhotoVariantSelector.cacheKeyFor(photo) }
    var retryTick by remember(photo.id) { mutableIntStateOf(0) }
    val loadState =
        rememberVenuePhotoState(
            cacheKey = cacheKey,
            url = detailUrl,
            variant = MediaImageVariant.DETAIL,
            imageCache = imageCache,
            retryTick = retryTick,
        )
    val label = photo.caption?.takeIf { it.isNotBlank() } ?: "Venue ${photo.photoType} photo"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { VenuePhotoPreviewTitle(onDismiss = onDismiss) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 320.dp),
                ) {
                    VenuePhotoContentBox(
                        loadState = loadState,
                        contentDescription = label,
                        onRetry = { retryTick++ },
                    )
                }
                StatusPill(label = photo.photoType, tone = StatusTone.HEALTHY)
                photo.caption?.takeIf { it.isNotBlank() }?.let { captionText ->
                    Text(text = captionText, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun VenuePhotoPreviewTitle(onDismiss: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "Venue Photo",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )
        IconButton(onClick = onDismiss, modifier = Modifier.size(48.dp)) {
            Icon(imageVector = Icons.Outlined.Close, contentDescription = "Close photo preview")
        }
    }
}

@Composable
private fun VenuePhotoContentBox(
    loadState: VenuePhotoLoadState,
    contentDescription: String,
    onRetry: () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxSize(),
    ) {
        when (loadState) {
            VenuePhotoLoadState.Missing -> VenuePhotoMissingPlaceholder()
            VenuePhotoLoadState.Loading -> CircularProgressIndicator(modifier = Modifier.size(22.dp))
            is VenuePhotoLoadState.Loaded ->
                Image(
                    bitmap = loadState.bitmap,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            is VenuePhotoLoadState.Failed ->
                VenuePhotoFailedPlaceholder(message = loadState.message, onRetry = onRetry)
        }
    }
}

@Composable
private fun VenuePhotoMissingPlaceholder() {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Photo,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = "Photo unavailable",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun VenuePhotoFailedPlaceholder(
    message: String,
    onRetry: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(8.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.BrokenImage,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        OutlinedButton(
            onClick = onRetry,
            modifier = Modifier.heightIn(min = 36.dp),
        ) {
            Text("Retry", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun rememberVenuePhotoState(
    cacheKey: String,
    url: String?,
    variant: MediaImageVariant,
    imageCache: MediaImageCache?,
    retryTick: Int,
): VenuePhotoLoadState {
    var state by remember(cacheKey, url, variant, retryTick) {
        mutableStateOf<VenuePhotoLoadState>(
            if (url.isNullOrBlank()) VenuePhotoLoadState.Missing else VenuePhotoLoadState.Loading,
        )
    }
    LaunchedEffect(cacheKey, url, variant, retryTick) {
        val targetUrl = url?.trim()?.takeIf { it.isNotEmpty() }
        if (targetUrl == null) {
            state = VenuePhotoLoadState.Missing
            return@LaunchedEffect
        }
        state = VenuePhotoLoadState.Loading
        state = loadPublicVenueBitmap(cacheKey, targetUrl, variant, imageCache)
    }
    return state
}

private suspend fun loadPublicVenueBitmap(
    cacheKey: String,
    url: String,
    variant: MediaImageVariant,
    imageCache: MediaImageCache?,
): VenuePhotoLoadState =
    withContext(Dispatchers.IO) {
        try {
            val cached = imageCache?.get(cacheKey, variant)
            val bytes =
                cached?.bytes
                    ?: downloadBoundedPublicImage(url)?.also { downloaded ->
                        imageCache?.put(
                            cacheKey = cacheKey,
                            variant = variant,
                            visibility = MediaVisibility.PUBLIC,
                            sourceUrl = url,
                            bytes = downloaded,
                        )
                    }
            if (bytes == null || bytes.isEmpty()) {
                return@withContext VenuePhotoLoadState.Failed("Could not load photo")
            }
            val bitmap = decodeBoundedBitmap(bytes, variant.maxDimensionPx)
            if (bitmap != null) {
                VenuePhotoLoadState.Loaded(bitmap)
            } else {
                VenuePhotoLoadState.Failed("Invalid image data")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            VenuePhotoLoadState.Failed("Could not load photo")
        }
    }

private fun downloadBoundedPublicImage(urlString: String): ByteArray? {
    if (!urlString.startsWith("https://") && !urlString.startsWith("http://")) {
        return null
    }
    val connection = (URI(urlString).toURL().openConnection() as? HttpURLConnection) ?: return null
    return try {
        connection.connectTimeout = CONNECT_TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", "image/webp,image/jpeg,image/png,image/*")
        if (connection.responseCode !in 200..299) {
            null
        } else {
            readStreamWithinLimit(connection)
        }
    } finally {
        connection.disconnect()
    }
}

private fun readStreamWithinLimit(connection: HttpURLConnection): ByteArray? =
    connection.inputStream.use { input ->
        val out = ByteArrayOutputStream()
        val buf = ByteArray(STREAM_BUFFER_BYTES)
        var total = 0
        var exceeded = false
        var read = input.read(buf)
        while (read >= 0 && !exceeded) {
            total += read
            if (total > MediaPolicyConstants.VENUE_PHOTO_MAX_BYTES) {
                exceeded = true
            } else {
                out.write(buf, 0, read)
                read = input.read(buf)
            }
        }
        if (exceeded) null else out.toByteArray()
    }

private fun decodeBoundedBitmap(
    bytes: ByteArray,
    maxDimensionPx: Int,
): ImageBitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val pixelCount = bounds.outWidth.toLong() * bounds.outHeight.toLong()
    if (bounds.outWidth > MediaPolicyConstants.MAX_IMAGE_DIMENSION_PX ||
        bounds.outHeight > MediaPolicyConstants.MAX_IMAGE_DIMENSION_PX ||
        pixelCount > MediaPolicyConstants.MAX_IMAGE_PIXELS
    ) {
        return null
    }
    val decodeOpts =
        BitmapFactory.Options().apply {
            inSampleSize =
                MediaImagePreparer.calculateInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
        }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)?.asImageBitmap()
}

private const val CONNECT_TIMEOUT_MS = 8_000
private const val READ_TIMEOUT_MS = 10_000
private const val STREAM_BUFFER_BYTES = 8 * 1024
