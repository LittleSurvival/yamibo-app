package me.thenano.yamibo.yamibo_app.util

import me.thenano.yamibo.yamibo_app.factory.FORUM_MOBILE_USER_AGENT
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import me.thenano.yamibo.yamibo_app.repository.download.normalizeDownloadImageUrl
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.repository.thread.PROTECTED_READER_IMAGE
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.annotation.InternalCoilApi
import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import okio.buffer
import coil3.PlatformContext
import coil3.compose.LocalPlatformContext
import coil3.network.CacheNetworkResponse
import coil3.network.NetworkRequest
import coil3.network.cachecontrol.CacheControlCacheStrategy
import coil3.network.NetworkHeaders
import io.ktor.http.Url
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.repository.download.DownloadImageFetcher
import me.thenano.yamibo.yamibo_app.repository.download.isCompleteDownloadedImage
import coil3.network.httpHeaders
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.YAMIBO_SITE
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.factory.IMAGE_ACCEPT

/**
 * Converts an image source into the URL or URI passed to Coil.
 *
 * Absolute network URLs and local `data:`, `content://`, or `file://` URIs are preserved. Relative
 * forum attachment paths are resolved against [YAMIBO_SITE].
 */
fun normalizeImageUrl(url: String): String = normalizeDownloadImageUrl(url)

internal fun buildImageNetworkHeaders(
    normalizedUrl: String,
    cookie: String,
    referer: String,
): NetworkHeaders = NetworkHeaders.Builder().apply {
    if (!normalizedUrl.startsWith("http://") && !normalizedUrl.startsWith("https://")) return@apply
    add("User-Agent", FORUM_MOBILE_USER_AGENT)
    add("Accept", IMAGE_ACCEPT)
    val target = try {
        Url(normalizedUrl)
    } catch (_: Exception) {
        return@apply
    }
    val forum = Url(YAMIBO_SITE)
    if (target.protocol == forum.protocol && target.host == forum.host && target.port == forum.port) {
        if (cookie.isNotBlank()) add("Cookie", cookie)
        add("Referer", referer)
    }
}.build()

internal fun imageSourceForDiagnostics(url: String): String {
    val normalized = normalizeImageUrl(url)
    if (normalized.startsWith(PROTECTED_READER_IMAGE)) return "protected image"
    if (!normalized.startsWith("data:", ignoreCase = true)) return normalized

    val commaIndex = normalized.indexOf(',')
    val metadata = normalized
        .substring(0, if (commaIndex >= 0) commaIndex else normalized.length)
        .take(80)
    val payloadLength = if (commaIndex >= 0) normalized.length - commaIndex - 1 else 0
    return "$metadata,<inline data: $payloadLength chars>"
}

internal fun imageErrorForDiagnostics(errorMessage: String, url: String): String {
    val normalized = normalizeImageUrl(url)
    if (normalized.startsWith(PROTECTED_READER_IMAGE)) return errorMessage.replace(normalized, "protected image")
    if (!normalized.startsWith("data:", ignoreCase = true)) return errorMessage

    val sourceSummary = imageSourceForDiagnostics(normalized)
    return when {
        errorMessage.contains(normalized) -> errorMessage.replace(normalized, sourceSummary)
        errorMessage.contains("data:", ignoreCase = true) -> "Failed to load $sourceSummary"
        else -> errorMessage
    }
}

private fun readerImageCacheKey(url: String, cookie: String): String =
    if (url.startsWith("https://") || url.startsWith("http://")) readerAccessScope(cookie) + "|" + url else url

internal fun readerDownloadImageFetcher(context: PlatformContext, cookieProvider: suspend () -> String) =
    DownloadImageFetcher(cookieProvider) { url, cookie -> readFreshReaderImage(context, url, cookie) }

@OptIn(ExperimentalCoilApi::class, InternalCoilApi::class)
internal suspend fun readFreshReaderImage(context: PlatformContext, url: String, cookie: String): ByteArray? =
    withContext(Dispatchers.Default) {
        if (url.startsWith(PROTECTED_READER_IMAGE)) return@withContext null
        val cache = SingletonImageLoader.get(context).diskCache ?: return@withContext null
        cache.openSnapshot(readerImageCacheKey(url, cookie))?.use { snapshot ->
            // A committed Coil snapshot holds the response headers and original body together.
            val response = cache.fileSystem.read(snapshot.metadata) { CacheNetworkResponse.readFrom(this) }
            val headers = response.headers
            // Coil does not store the original request headers used to select a Vary representation.
            if (response.code != 200 || headers["Content-Range"] != null || headers["Vary"] != null ||
                response.requestMillis <= 0 || response.responseMillis < response.requestMillis) return@use null
            val request = NetworkRequest(url = url, headers = buildImageNetworkHeaders(url, cookie, YAMIBO_SITE))
            if (CacheControlCacheStrategy().read(response, request, Options(context)).response == null) return@use null
            val length = headers["Content-Length"]
            if (length != null && headers["Content-Encoding"] == null &&
                length.toLongOrNull() != cache.fileSystem.metadata(snapshot.data).size) return@use null
            val bytes = cache.fileSystem.read(snapshot.data) { readByteArray() }
            bytes.takeIf { isCompleteDownloadedImage(it, headers["Content-Type"]) }
        }
    }

fun buildImageRequest(
    context: PlatformContext,
    url: String,
    cookie: String = "",
    referer: String = YAMIBO_SITE,
    retryKey: Int = 0,
    enableCrossfade: Boolean = true,
): ImageRequest {
    val fullUrl = normalizeImageUrl(url)
    val cacheKey = readerImageCacheKey(fullUrl, cookie)
    return ImageRequest.Builder(context)
        .data(fullUrl)
        .memoryCacheKey(cacheKey)
        .diskCacheKey(cacheKey)
        .precision(Precision.INEXACT)
        .httpHeaders(buildImageNetworkHeaders(fullUrl, cookie, referer))
        .crossfade(enableCrossfade)
        .apply {
            if (retryKey > 0 || fullUrl.startsWith(PROTECTED_READER_IMAGE)) {
                memoryCachePolicy(CachePolicy.DISABLED)
                diskCachePolicy(CachePolicy.DISABLED)
            }
        }
        .build()
}

@Composable
fun rememberImageRequest(url: String, retryKey: Int = 0, enableCrossfade: Boolean = true): ImageRequest {
    val context = LocalPlatformContext.current
    val authRepo = LocalAuthRepository.current
    val fullUrl = remember(url) { normalizeImageUrl(url) }
    val cookie = if (fullUrl.startsWith("http://") || fullUrl.startsWith("https://")) {
        authRepo.cookieStore.load().orEmpty()
    } else ""

    return remember(fullUrl, cookie, retryKey, enableCrossfade) {
        buildImageRequest(
            context = context,
            url = fullUrl,
            cookie = cookie,
            retryKey = retryKey,
            enableCrossfade = enableCrossfade,
        )
    }
}

internal class ArchivedImageFetcher(private val downloads: DownloadRepository) : Fetcher.Factory<Uri> {
    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.scheme != "yamibo-image") return null
        return Fetcher {
            val source = downloads.openArchivedImage(data.toString())
            SourceFetchResult(ImageSource(source.buffer(), options.fileSystem), null, DataSource.DISK)
        }
    }
}
