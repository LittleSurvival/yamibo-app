package me.thenano.yamibo.yamibo_app.thread.image

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import coil3.PlatformContext
import okio.BufferedSource
import kotlin.math.abs
import kotlin.math.ceil

data class ImageActionResult(
    val successMessage: String? = null,
    val errorMessage: String? = null,
)

/**
 * Handle cross-platform copying, sharing, and saving of raw image data.
 * The implementations download the image locally to process the action natively.
 */
expect suspend fun copyImageToClipboard(context: PlatformContext, url: String, cookie: String, referer: String): ImageActionResult

expect suspend fun shareImageToApp(context: PlatformContext, url: String, cookie: String, referer: String): ImageActionResult

expect suspend fun saveImageToGallery(context: PlatformContext, url: String, cookie: String, referer: String): ImageActionResult

/** A crop in original pixels, kept only while the user is inspecting the current image. */
internal data class ReaderImageRegion(val bitmap: ImageBitmap, val bounds: IntRect, val original: IntSize)

internal expect fun decodeReaderRegion(source: BufferedSource, visible: Rect, preview: IntSize): ReaderImageRegion?

internal fun IntSize.readerCrop(visible: Rect, preview: IntSize): IntRect? {
    if (width <= preview.width && height <= preview.height) return null
    // Ignore an orientation mismatch rather than drawing a rotated crop over the preview.
    if (abs(width.toLong() * preview.height - height.toLong() * preview.width) > width.toLong() + height) return null
    if (visible.isEmpty) return null
    // WebP's chroma subsampling rounds crop origins down to even coordinates.
    val crop = IntRect(
        (visible.left * width).toInt().coerceIn(0, width) and -2,
        (visible.top * height).toInt().coerceIn(0, height) and -2,
        ceil(visible.right * width).toInt().coerceIn(0, width),
        ceil(visible.bottom * height).toInt().coerceIn(0, height),
    )
    // Limit both the texture dimensions and the decoded allocation, even for very long scans.
    return crop.takeIf { it.width in 1..4096 && it.height in 1..4096 && it.width.toLong() * it.height <= 8_000_000L }
}
