package me.thenano.yamibo.yamibo_app.thread.image

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.toBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import platform.Photos.*
import kotlinx.coroutines.withContext
import okio.BufferedSource
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use
import platform.Foundation.NSData
import platform.Foundation.dataWithBytes
import platform.UIKit.*
import me.thenano.yamibo.yamibo_app.Logger
import me.thenano.yamibo.yamibo_app.util.buildImageRequest
import me.thenano.yamibo.yamibo_app.util.imageErrorForDiagnostics
import me.thenano.yamibo.yamibo_app.util.normalizeImageUrl
import me.thenano.yamibo.yamibo_app.i18n.i18n

private data class ImageBytesResult(
    val bytes: ByteArray? = null,
    val errorMessage: String? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as ImageBytesResult

        if (!bytes.contentEquals(other.bytes)) return false
        if (errorMessage != other.errorMessage) return false

        return true
    }

    override fun hashCode(): Int {
        var result = bytes?.contentHashCode() ?: 0
        result = 31 * result + errorMessage.hashCode()
        return result
    }
}

private suspend fun downloadImageBytes(
    context: PlatformContext,
    url: String,
    cookie: String,
    referer: String
): ImageBytesResult {
    return withContext(Dispatchers.Default) {
        try {
            val imageLoader = SingletonImageLoader.get(context)

            val request = buildImageRequest(
                context = context,
                url = url,
                cookie = cookie,
                referer = referer,
                enableCrossfade = false,
            )

            val result = imageLoader.execute(request)
            if (result !is SuccessResult) {
                val detail = imageErrorForDiagnostics(
                    (result as? ErrorResult)?.throwable?.message
                        ?: i18n("圖片請求沒有回傳可用錯誤原因"),
                    url,
                )
                return@withContext ImageBytesResult(errorMessage = i18n("下載圖片失敗：{}", detail))
            }

            val diskCacheKey = result.diskCacheKey
            if (diskCacheKey != null) {
                val diskCache = imageLoader.diskCache
                val snapshot = diskCache?.openSnapshot(diskCacheKey)
                if (snapshot != null) {
                    val bytes = try {
                        diskCache.fileSystem.read(snapshot.data) { readByteArray() }
                    } finally {
                        snapshot.close()
                    }
                    return@withContext ImageBytesResult(bytes = bytes)
                }
            }

            val bytes = result.image.toPngByteArray()
            if (bytes != null) {
                ImageBytesResult(bytes = bytes)
            } else {
                ImageBytesResult(errorMessage = i18n("下載圖片失敗：圖片已下載但無法轉換成 PNG"))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            val detail = imageErrorForDiagnostics(e.message ?: i18n("未知錯誤"), url)
            if (normalizeImageUrl(url).startsWith("data:", ignoreCase = true)) {
                Logger.w(TAG, "Image request failed: $detail")
            } else {
                Logger.e(TAG, "Image request failed", e)
            }
            ImageBytesResult(errorMessage = i18n("下載圖片失敗：{}", detail))
        }
    }
}

private fun coil3.Image.toPngByteArray(): ByteArray? {
    return try {
        Image.makeFromBitmap(toBitmap()).use { skiaImage ->
            skiaImage.encodeToData(EncodedImageFormat.PNG)?.use { data -> data.bytes }
        }
    } catch (error: Exception) {
        Logger.w(TAG, "Failed to encode image as PNG", error)
        null
    }
}

private const val TAG = "ImageActionHandler"

internal actual fun decodeReaderRegion(source: BufferedSource, visible: Rect, preview: IntSize): ReaderImageRegion? {
    // Skia needs contiguous encoded bytes and may decode the entire source internally.
    if (source.request(32L * 1024 * 1024 + 1)) return null
    return Image.makeFromEncoded(source.readByteArray()).use { image ->
        val size = IntSize(image.width, image.height)
        if (size.width.toLong() * size.height > 32_000_000L) return@use null
        val crop = size.readerCrop(visible, preview) ?: return@use null
        val bitmap = Bitmap()
        if (!bitmap.allocN32Pixels(crop.width, crop.height) ||
            !image.readPixels(null, bitmap, crop.left, crop.top, cache = false)
        ) {
            bitmap.close()
            return@use null
        }
        bitmap.setImmutable()
        ReaderImageRegion(bitmap.asComposeImageBitmap(), crop, size)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.toUIImage(): UIImage? {
    if (isEmpty()) return null
    val nsData = usePinned { pinned ->
        NSData.dataWithBytes(pinned.addressOf(0), size.toULong())
    }
    return UIImage.imageWithData(nsData)
}

private fun UIViewController.topMostViewController(): UIViewController {
    var current = this
    while (current.presentedViewController != null) {
        current = current.presentedViewController!!
    }
    return current
}

actual suspend fun copyImageToClipboard(
    context: PlatformContext,
    url: String,
    cookie: String,
    referer: String
): ImageActionResult {
    val result = downloadImageBytes(context, url, cookie, referer)
    val bytes = result.bytes ?: return ImageActionResult(errorMessage = result.errorMessage)
    val image = bytes.toUIImage() ?: return ImageActionResult(errorMessage = i18n("複製圖片失敗：圖片資料無法轉換為系統圖片"))
    withContext(Dispatchers.Main) {
        UIPasteboard.generalPasteboard.image = image
    }
    return ImageActionResult(successMessage = i18n("已複製圖片"))
}

actual suspend fun shareImageToApp(
    context: PlatformContext,
    url: String,
    cookie: String,
    referer: String
): ImageActionResult {
    val result = downloadImageBytes(context, url, cookie, referer)
    val bytes = result.bytes ?: return ImageActionResult(errorMessage = result.errorMessage)
    val image = bytes.toUIImage() ?: return ImageActionResult(errorMessage = i18n("分享圖片失敗：圖片資料無法轉換為系統圖片"))
    withContext(Dispatchers.Main) {
        val activityViewController = UIActivityViewController(listOf(image), null)
        val rootViewController = UIApplication.sharedApplication.keyWindow?.rootViewController
            ?: return@withContext
        rootViewController.topMostViewController()
            .presentViewController(activityViewController, animated = true, completion = null)
    }
    return ImageActionResult()
}

@OptIn(ExperimentalForeignApi::class)
actual suspend fun saveImageToGallery(
    context: PlatformContext,
    url: String,
    cookie: String,
    referer: String
) : ImageActionResult {
    val authorized = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            PHPhotoLibrary.requestAuthorizationForAccessLevel(PHAccessLevelAddOnly) { status ->
                if (continuation.isActive) continuation.resume(status == PHAuthorizationStatusAuthorized)
            }
        }
    }
    if (!authorized) return ImageActionResult(errorMessage = i18n("無法儲存圖片：請在系統設定允許加入相簿"))
    val result = downloadImageBytes(context, url, cookie, referer)
    val bytes = result.bytes ?: return ImageActionResult(errorMessage = result.errorMessage)
    val image = bytes.toUIImage() ?: return ImageActionResult(errorMessage = i18n("儲存圖片失敗：圖片資料無法轉換為系統圖片"))
    return withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { continuation ->
            PHPhotoLibrary.sharedPhotoLibrary().performChanges(
                changeBlock = { PHAssetChangeRequest.creationRequestForAssetFromImage(image) },
                completionHandler = { success, error ->
                    if (continuation.isActive) continuation.resume(
                        if (success) ImageActionResult(successMessage = i18n("已儲存圖片至相簿"))
                        else ImageActionResult(errorMessage = i18n("儲存圖片失敗：{}", error?.localizedDescription ?: i18n("未知錯誤")))
                    )
                },
            )
        }
    }
}
