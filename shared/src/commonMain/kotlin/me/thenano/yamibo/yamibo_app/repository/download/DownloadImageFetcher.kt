package me.thenano.yamibo.yamibo_app.repository.download

import io.github.littlesurvival.YamiboRoute
import io.github.littlesurvival.fetch.FetchFactory
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.store.settings.SettingsStore
import me.thenano.yamibo.yamibo_app.util.time.deviceLocalDay
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import io.ktor.http.contentType
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.parser.Parser
import me.thenano.yamibo.yamibo_app.factory.HttpClientFactory
import me.thenano.yamibo.yamibo_app.factory.IMAGE_ACCEPT

internal class DownloadQuotaExceededException : IllegalStateException("今日下載額度已用完，請明天再試。")

internal class DownloadQuotaLedger(
    private val settingsStore: SettingsStore?,
    private val today: () -> String = ::deviceLocalDay,
) {
    private companion object {
        const val KEY = "download_daily_usage"
        val mutex = Mutex()
    }

    private var fallback = ""
    private val usage = MutableStateFlow(read(today()))
    val state = usage.asStateFlow()

    private fun read(day: String): DailyDownloadQuota {
        val record = settingsStore?.getString(KEY, "") ?: fallback
        val bytes = if (record.substringBefore(':') == day) record.substringAfter(':', "").toLongOrNull() else null
        return DailyDownloadQuota(bytes?.coerceAtLeast(0L) ?: 0L)
    }

    suspend fun refresh() = mutex.withLock { usage.value = read(today()) }

    suspend fun requireAvailable() {
        refresh()
        if (usage.value.exhausted) throw DownloadQuotaExceededException()
    }

    // Requests already in flight can finish. Attribute their full contents to the day of completion.
    suspend fun charge(bytes: Long) = withContext(NonCancellable) {
        require(bytes >= 0L)
        mutex.withLock {
            val day = today()
            val used = read(day).usedBytes
            val total = used + minOf(bytes, Long.MAX_VALUE - used)
            fallback = "$day:$total"
            settingsStore?.putString(KEY, fallback)
            usage.value = DailyDownloadQuota(total)
        }
    }
}

open class DownloadImageFetcher(
    private val cookieProvider: suspend () -> String,
    private val readFreshImage: (suspend (url: String, cookie: String) -> ByteArray?)?,
) {
    constructor(cookieProvider: suspend () -> String) : this(cookieProvider, null)

    private val client by lazy { HttpClientFactory.create() }

    suspend fun fetchForDownload(url: String): ByteArray = fetchForDownload(url, null)

    internal suspend fun fetchForDownload(url: String, quota: DownloadQuotaLedger?, forceNetwork: Boolean = false): ByteArray {
        if (!forceNetwork) cachedImage(url)?.let { return it }
        quota?.requireAvailable()
        return fetch(url).also { quota?.charge(it.size.toLong()) }
    }

    private suspend fun cachedImage(url: String): ByteArray? {
        val readerCache = readFreshImage ?: return null
        val cookie = cookieProvider()
        val cached = try {
            readerCache(normalizeDownloadImageUrl(url), cookie)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        return if (cached != null && readerAccessScope(cookie) == readerAccessScope(cookieProvider())) cached
        else null
    }

    open suspend fun fetch(url: String): ByteArray {
        val normalized = normalizeDownloadImageUrl(url)
        val forum = Url(YamiboRoute.Domain.build())
        val target = Url(normalized)
        val response = client.get(target) {
            header(HttpHeaders.UserAgent, FetchFactory.Device.MOBILE.userAgent)
            header(HttpHeaders.Accept, IMAGE_ACCEPT)
            if (target.protocol == forum.protocol && target.host == forum.host && target.port == forum.port) {
                val cookie = cookieProvider()
                if (cookie.isNotBlank()) header(HttpHeaders.Cookie, cookie)
                header(HttpHeaders.Referrer, forum.toString())
            }
        }
        check(response.status.isSuccess() && response.status.value != 206) { "HTTP ${response.status.value}" }
        val bytes = response.body<ByteArray>()
        val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        check(bytes.isNotEmpty() && (response.headers[HttpHeaders.ContentEncoding] != null ||
            length == null || length == bytes.size.toLong())) { "圖片資料不完整" }
        check(isCompleteDownloadedImage(bytes, response.contentType()?.toString())) { "圖片資料不完整" }
        return bytes
    }
}

/** Check the original body before it becomes an offline copy, including bodies read from Coil. */
fun isCompleteDownloadedImage(bytes: ByteArray, contentType: String?): Boolean {
    if (bytes.isEmpty()) return false
    val isSvg = contentType?.substringBefore(';')?.trim()?.equals("image/svg+xml", ignoreCase = true) == true ||
        bytes.decodeToString(0, minOf(bytes.size, 256)).trimStart().let { it.startsWith("<svg") || it.startsWith("<?xml") }
    if (!isSvg) return isReadableDownloadedBitmap(bytes)
    val xml = bytes.decodeToString().trim()
    val root = Ksoup.parse(xml, parser = Parser.xmlParser()).children().firstOrNull()
    return root?.tagName() == "svg" && (xml.endsWith("</svg>") || xml.endsWith("/>"))
}

internal expect fun isReadableDownloadedBitmap(bytes: ByteArray): Boolean

fun normalizeDownloadImageUrl(url: String): String {
    val trimmed = url.trim()
    if (trimmed.startsWith("data:")) return trimmed
    val source = repairMalformedImageUri(trimmed)
    return when {
        source.startsWith("//") -> "https:$source"
        source.startsWith("data:", ignoreCase = true) || source.contains("://") -> source
        else -> "${YamiboRoute.Domain.build().trimEnd('/')}/${source.removePrefix("/")}"
    }
}

private fun repairMalformedImageUri(url: String): String {
    val domain = YamiboRoute.Domain.build().trimEnd('/')
    val offset = domain.length + 1
    val repaired = when {
        url.startsWith("http://data:image/", ignoreCase = true) -> url.substring("http://".length)
        url.startsWith("https://data:image/", ignoreCase = true) -> url.substring("https://".length)
        url.getOrNull(domain.length) != '/' -> url
        url.startsWith(domain, ignoreCase = true) && url.startsWith("data:", offset, ignoreCase = true) ->
            url.substring(offset)
        url.startsWith(domain) && (url.startsWith("yamibo-image://", offset) ||
            url.startsWith("content://", offset) || url.startsWith("file://", offset)) -> url.substring(offset)
        else -> url
    }
    return if (repaired.startsWith("data:", ignoreCase = true) && !repaired.startsWith("data:")) {
        "data:${repaired.substring("data:".length)}"
    } else {
        repaired
    }
}
