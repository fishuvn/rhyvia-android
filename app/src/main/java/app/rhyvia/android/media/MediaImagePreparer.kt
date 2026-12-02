package app.rhyvia.android.media

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import app.rhyvia.android.core.model.AppError
import app.rhyvia.android.core.model.CanonicalErrorCode
import app.rhyvia.android.core.model.MediaPolicyConstants
import app.rhyvia.android.core.model.MediaPurpose
import app.rhyvia.android.core.network.ApiOutcome
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class ImageBounds(
    val width: Int,
    val height: Int,
)

class PreparedMediaPayload(
    val bytes: ByteArray,
    val mimeType: String,
    val width: Int,
    val height: Int,
    val exifStripped: Boolean = true,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PreparedMediaPayload) return false
        return bytes.contentEquals(other.bytes) &&
            mimeType == other.mimeType &&
            width == other.width &&
            height == other.height &&
            exifStripped == other.exifStripped
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + exifStripped.hashCode()
        return result
    }
}

/**
 * Pure Android-framework image preparation helper (zero native third-party `.so` dependencies).
 *
 * Enforces M8 dimension and byte-size ceilings (`1600px / 8 MB` for venue photos,
 * `640px / 4 MB` for avatars), applies EXIF orientation into pixel data, and re-encodes
 * cleanly so EXIF metadata (including GPS coordinates) is stripped before upload.
 */
object MediaImagePreparer {
    private const val MAX_RAW_STREAM_BYTES = 24 * 1024 * 1024
    private const val STREAM_BUFFER_SIZE = 8 * 1024
    private val ENCODE_QUALITIES = intArrayOf(85, 75, 65)

    fun calculateInSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        maxDimensionPx: Int,
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) return 1
        var inSampleSize = 1
        val longestEdge = max(srcWidth, srcHeight)
        while ((longestEdge / (inSampleSize * 2)) >= maxDimensionPx) {
            inSampleSize *= 2
        }
        return inSampleSize
    }

    fun calculateTargetDimensions(
        srcWidth: Int,
        srcHeight: Int,
        maxDimensionPx: Int,
    ): ImageBounds {
        if (srcWidth <= 0 || srcHeight <= 0 || maxDimensionPx <= 0) {
            return ImageBounds(width = srcWidth.coerceAtLeast(1), height = srcHeight.coerceAtLeast(1))
        }
        val longest = max(srcWidth, srcHeight)
        if (longest <= maxDimensionPx) {
            return ImageBounds(width = srcWidth, height = srcHeight)
        }
        val scale = maxDimensionPx.toDouble() / longest.toDouble()
        return ImageBounds(
            width = (srcWidth * scale).roundToInt().coerceAtLeast(1),
            height = (srcHeight * scale).roundToInt().coerceAtLeast(1),
        )
    }

    fun validateRawImageInput(
        byteSize: Long,
        width: Int,
        height: Int,
        purpose: MediaPurpose,
    ): AppError? {
        val pixelCount = width.toLong() * height.toLong()
        return when {
            byteSize <= 0L ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Selected image is empty.", false)
            width <= 0 || height <= 0 ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Could not decode image dimensions.", false)
            width > MediaPolicyConstants.MAX_IMAGE_DIMENSION_PX ||
                height > MediaPolicyConstants.MAX_IMAGE_DIMENSION_PX ->
                AppError(
                    CanonicalErrorCode.VALIDATION_ERROR,
                    "Image exceeds maximum dimension of ${MediaPolicyConstants.MAX_IMAGE_DIMENSION_PX}px.",
                    false,
                )
            pixelCount > MediaPolicyConstants.MAX_IMAGE_PIXELS ->
                AppError(
                    CanonicalErrorCode.VALIDATION_ERROR,
                    "Image exceeds maximum 25 MP resolution limit for ${purpose.wireValue}.",
                    false,
                )
            else -> null
        }
    }

    fun validatePreparedPayload(
        bytes: ByteArray,
        mimeType: String,
        purpose: MediaPurpose,
    ): AppError? {
        val maxBytes = MediaPolicyConstants.maxUploadBytes(purpose)
        return when {
            bytes.isEmpty() ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Prepared image payload is empty.", false)
            !MediaPolicyConstants.isAllowedMimeType(mimeType) ->
                AppError(CanonicalErrorCode.VALIDATION_ERROR, "Unsupported image MIME type: $mimeType.", false)
            bytes.size.toLong() > maxBytes ->
                AppError(
                    CanonicalErrorCode.VALIDATION_ERROR,
                    "Prepared image exceeds maximum allowed size of ${maxBytes / (1024L * 1024L)} MB.",
                    false,
                )
            else -> null
        }
    }

    fun prepareFromUri(
        contentResolver: ContentResolver,
        uri: Uri,
        purpose: MediaPurpose,
    ): ApiOutcome<PreparedMediaPayload> {
        val rawBytes =
            readBoundedBytes(contentResolver, uri)
                ?: return ApiOutcome.Failure(
                    AppError(
                        code = CanonicalErrorCode.VALIDATION_ERROR,
                        message = "Could not read selected image or image exceeds 24 MB raw limit.",
                        retryable = false,
                    ),
                )
        return prepareFromBytes(rawBytes, purpose)
    }

    fun prepareFromBytes(
        rawBytes: ByteArray,
        purpose: MediaPurpose,
    ): ApiOutcome<PreparedMediaPayload> {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, boundsOpts)
        val rawError =
            validateRawImageInput(
                byteSize = rawBytes.size.toLong(),
                width = boundsOpts.outWidth,
                height = boundsOpts.outHeight,
                purpose = purpose,
            )
        if (rawError != null) return ApiOutcome.Failure(rawError)

        val maxDim = MediaPolicyConstants.maxDimensionForPurpose(purpose)
        val orientation = readExifOrientation(rawBytes)
        val decodeOpts =
            BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, maxDim)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
        val sampled =
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return ApiOutcome.Failure(
                    AppError(CanonicalErrorCode.VALIDATION_ERROR, "Could not decode image bytes.", false),
                )

        var workingBitmap = sampled
        return try {
            val oriented = applyExifOrientation(workingBitmap, orientation)
            if (oriented !== workingBitmap) {
                workingBitmap.recycle()
                workingBitmap = oriented
            }
            val target = calculateTargetDimensions(workingBitmap.width, workingBitmap.height, maxDim)
            if (workingBitmap.width != target.width || workingBitmap.height != target.height) {
                val scaled = Bitmap.createScaledBitmap(workingBitmap, target.width, target.height, true)
                if (scaled !== workingBitmap) {
                    workingBitmap.recycle()
                    workingBitmap = scaled
                }
            }
            encodeWithoutExif(workingBitmap, purpose)
        } finally {
            if (!workingBitmap.isRecycled) {
                workingBitmap.recycle()
            }
        }
    }

    private fun readBoundedBytes(
        contentResolver: ContentResolver,
        uri: Uri,
    ): ByteArray? =
        runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(STREAM_BUFFER_SIZE)
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_RAW_STREAM_BYTES) return null
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull()

    private fun readExifOrientation(rawBytes: ByteArray): Int =
        runCatching {
            ExifInterface(ByteArrayInputStream(rawBytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    private fun applyExifOrientation(
        bitmap: Bitmap,
        orientation: Int,
    ): Bitmap {
        val matrix = Matrix()
        val transformed =
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> {
                    matrix.setScale(-1f, 1f)
                    true
                }
                ExifInterface.ORIENTATION_ROTATE_180 -> {
                    matrix.setRotate(180f)
                    true
                }
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                    matrix.setScale(1f, -1f)
                    true
                }
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    matrix.setRotate(90f)
                    matrix.postScale(-1f, 1f)
                    true
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> {
                    matrix.setRotate(90f)
                    true
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    matrix.setRotate(-90f)
                    matrix.postScale(-1f, 1f)
                    true
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> {
                    matrix.setRotate(-90f)
                    true
                }
                else -> false
            }
        if (!transformed) return bitmap
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun encodeWithoutExif(
        bitmap: Bitmap,
        purpose: MediaPurpose,
    ): ApiOutcome<PreparedMediaPayload> {
        val (format, mimeType) =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY to "image/webp"
            } else {
                Bitmap.CompressFormat.JPEG to "image/jpeg"
            }
        val maxBytes = MediaPolicyConstants.maxUploadBytes(purpose)
        for (quality in ENCODE_QUALITIES) {
            val out = ByteArrayOutputStream()
            val encoded = bitmap.compress(format, quality, out)
            val bytes = out.toByteArray()
            if (encoded && bytes.isNotEmpty() && bytes.size.toLong() <= maxBytes) {
                return ApiOutcome.Success(
                    PreparedMediaPayload(
                        bytes = bytes,
                        mimeType = mimeType,
                        width = bitmap.width,
                        height = bitmap.height,
                        exifStripped = true,
                    ),
                )
            }
        }
        return ApiOutcome.Failure(
            AppError(
                code = CanonicalErrorCode.VALIDATION_ERROR,
                message = "Could not compress image within ${maxBytes / (1024L * 1024L)} MB policy limit.",
                retryable = false,
            ),
        )
    }
}
