package me.thenano.yamibo.yamibo_app.repository.download

import io.github.littlesurvival.dto.page.ComicImage
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8

@Serializable
sealed interface DownloadTaskKey {
    val stableId: String
}

@Serializable
data class ThreadPageDownloadKey(
    val tid: Int,
    val page: Int,
    val authorId: Int? = null,
) : DownloadTaskKey {
    override val stableId: String
        get() = "thread_${tid}_page_${page}_author_${authorId ?: "all"}"

}

internal val DownloadTaskKey.parentDirectory: String? get() = when (this) {
    is ThreadPageDownloadKey -> null
    is TagMangaChapterDownloadKey -> tagStableId
    is RssMangaChapterDownloadKey -> rssStableId
}

internal val DownloadTaskKey.itemDirectory: String get() = when (this) {
    is ThreadPageDownloadKey -> stableId
    is TagMangaChapterDownloadKey -> chapterStableId
    is RssMangaChapterDownloadKey -> chapterStableId
}

/** Read-time image reference carried through the readers' URL-based navigation. */
@Serializable
data class MissingThreadImage(
    val key: DownloadTaskKey,
    val storageId: String,
    val sourceUrl: String,
) {
    internal fun readerUri(): String = PREFIX + Json.encodeToString(this).encodeUtf8().base64Url()

    companion object {
        private const val PREFIX = "yamibo-missing://"

        fun isReaderUri(url: String): Boolean = url.startsWith(PREFIX)

        fun fromReaderUri(url: String): MissingThreadImage? {
            if (!isReaderUri(url)) return null
            val payload = url.removePrefix(PREFIX).decodeBase64()?.utf8() ?: return null
            return runCatching { Json.decodeFromString<MissingThreadImage>(payload) }.getOrElse {
                // Older saved reader URLs encode a concrete thread key without a type discriminator.
                runCatching { Json.decodeFromString<LegacyThreadImage>(payload) }
                    .getOrNull()?.let { MissingThreadImage(it.key, it.storageId, it.sourceUrl) }
            }
        }
    }
}

@Serializable
private data class LegacyThreadImage(val key: ThreadPageDownloadKey, val storageId: String, val sourceUrl: String)

@Serializable
data class TagMangaChapterDownloadKey(
    val tagId: Int,
    val tid: Int,
    val authorId: Int? = null,
) : DownloadTaskKey {
    override val stableId: String
        get() = "tag_manga_${tagId}_chapter_${tid}_author_${authorId ?: "all"}"

    val tagStableId: String
        get() = "tag_manga_$tagId"

    val chapterStableId: String
        get() = "chapter_${tid}_author_${authorId ?: "all"}"
}

@Serializable
data class RssMangaChapterDownloadKey(
    val subscriptionId: Long,
    val tid: Int,
    val authorId: Int? = null,
) : DownloadTaskKey {
    override val stableId: String
        get() = "rss_${subscriptionId}_chapter_${tid}_author_${authorId ?: "all"}"

    val rssStableId: String
        get() = "rss_$subscriptionId"

    val chapterStableId: String
        get() = "chapter_${tid}_author_${authorId ?: "all"}"
}

enum class DownloadStatus {
    NotDownloaded,
    Queued,
    Downloading,
    Downloaded,
    Failed,
    Paused,
    UpdateAvailable,
}

enum class DownloadStage {
    Preparing,
    FetchingContent,
    DownloadingText,
    DownloadingImages,
    Saving,
}

enum class DownloadPageKind {
    Normal,
    LastAtDownloadTime,
}

@Serializable
data class DownloadedImage(
    val sourceUrl: String,
    val fileName: String,
    val bytes: Long,
    val packed: Boolean = false,
    val digest: String? = null,
)

/** The archive generation changes only when the physical image pack is replaced. */
@Serializable
sealed interface DownloadManifest {
    val shared: Boolean
    val owner: Int?
    val missingImageCount: Int
    val key: DownloadTaskKey
    val images: List<DownloadedImage>
    val archiveId: String?
}

internal fun DownloadManifest.orderedSources(): List<String> {
    val order = when (this) {
        is TagMangaChapterManifest -> chapterImages.map { it.url }.ifEmpty { sourceOrder }
        is RssMangaChapterManifest -> chapterImages.map { it.url }.ifEmpty { sourceOrder }
        is ThreadPageDownloadManifest -> emptyList()
    }
    return order.ifEmpty { images.map { it.sourceUrl } }
}

@Serializable
internal data class ArchivedImage(val storageId: String, val key: DownloadTaskKey, val fileName: String, val generation: String, val sourceId: String,
    val owner: Int? = null, val digest: String? = null, val legacySourceId: String? = null, val accountTag: Long? = null) {
    fun uri() = PREFIX + Json.encodeToString(this).encodeUtf8().base64Url()

    companion object {
        const val PREFIX = "yamibo-image://"
        fun parse(uri: String): ArchivedImage? {
            if (!uri.startsWith(PREFIX)) return null
            return runCatching { Json.decodeFromString<ArchivedImage>(requireNotNull(uri.removePrefix(PREFIX).decodeBase64()).utf8()) }
                .getOrNull()?.takeIf { it.fileName.isSafeImageFileName() }
        }
    }
}

@Serializable
data class ThreadPageDownloadManifest(
    override val key: ThreadPageDownloadKey,
    val title: String,
    val downloadedAt: Long,
    val sourceTotalPages: Int,
    val pageKind: DownloadPageKind,
    val forumId: Int? = null,
    val forumName: String? = null,
    override val images: List<DownloadedImage> = emptyList(),
    override val archiveId: String? = null,
    override val shared: Boolean = false,
    override val owner: Int? = null,
    override val missingImageCount: Int = 0,
) : DownloadManifest

@Serializable
data class TagMangaChapterManifest(
    override val key: TagMangaChapterDownloadKey,
    val tagName: String,
    val tid: Int = key.tid,
    val title: String,
    val authorId: Int? = key.authorId,
    val tagPage: Int,
    val imageCount: Int,
    val downloadedAt: Long,
    val sourceUpdatedAt: Long? = null,
    override val images: List<DownloadedImage> = emptyList(),
    override val archiveId: String? = null,
    val sourceOrder: List<String> = emptyList(),
    override val shared: Boolean = false,
    override val owner: Int? = null,
    override val missingImageCount: Int = 0,
    /** Empty on older archives, which may only contain one page of posts. */
    val chapterImages: List<ComicImage> = emptyList(),
) : DownloadManifest

@Serializable
data class RssMangaChapterManifest(
    override val key: RssMangaChapterDownloadKey,
    val subscriptionTitle: String,
    val subscriptionQuery: String,
    val tid: Int = key.tid,
    val title: String,
    val authorId: Int? = key.authorId,
    val subscriptionPage: Int,
    val imageCount: Int,
    val downloadedAt: Long,
    val sourceUpdatedAt: Long? = null,
    override val images: List<DownloadedImage> = emptyList(),
    override val archiveId: String? = null,
    val sourceOrder: List<String> = emptyList(),
    override val shared: Boolean = false,
    override val owner: Int? = null,
    override val missingImageCount: Int = 0,
    /** Empty on older archives, which may only contain one page of posts. */
    val chapterImages: List<ComicImage> = emptyList(),
) : DownloadManifest

@Serializable
data class DownloadQueueEntry(
    val key: DownloadTaskKey,
    val title: String,
    val status: DownloadStatus,
    val progressCurrent: Int = 0,
    val progressTotal: Int = 0,
    val stage: DownloadStage? = null,
    val message: String? = null,
    val updatedAt: Long = 0L,
    // Legacy queues have only updatedAt; use it once when decoding older entries.
    val queuedAt: Long = updatedAt,
    val owner: Int? = null,
    val refreshSource: Boolean = false,
    val accountTag: Long? = null,
) {
    val isActiveDownload: Boolean get() = status == DownloadStatus.Queued || status == DownloadStatus.Downloading
}

class DownloadLibraryExport(val location: String?, val recoveryCode: String)

data class DailyDownloadQuota(val usedBytes: Long = 0L) {
    val limitBytes: Long get() = 1_000_000_000L
    val exhausted: Boolean get() = usedBytes >= limitBytes
}

data class DownloadQueueSummary(
    val queued: Int = 0,
    val downloading: Int = 0,
    val downloaded: Int = 0,
    val failed: Int = 0,
    val updateAvailable: Int = 0,
) {
    val active: Int get() = queued + downloading
}

data class DownloadedContentSummary(
    val totalItems: Int = 0,
    val threadPages: Int = 0,
    val tagMangaChapters: Int = 0,
    val rssMangaChapters: Int = 0,
    val imageCount: Int = 0,
    val imageBytes: Long = 0L,
    val threadImageBytes: Long = 0L,
    val tagMangaImageBytes: Long = 0L,
    val rssMangaImageBytes: Long = 0L,
)

@Serializable
data class DownloadedContentGroup(
    val id: String,
    val title: String,
    val type: DownloadedContentGroupType,
    val itemCount: Int,
    val imageCount: Int,
    val imageBytes: Long,
    val items: List<DownloadedContentItem>,
    val filterKey: String = "",
    val filterLabel: String = "",
    val latestDownloadedAt: Long = 0L,
)

enum class DownloadedContentGroupType {
    Thread,
    TagManga,
    RssManga,
}

@Serializable
data class DownloadedContentItem(
    val sortPage: Int = 0,
    val sharedImages: Map<String, Long> = emptyMap(),
    val otherKeys: List<DownloadTaskKey> = emptyList(),
    val needsMigration: Boolean = false,
    val key: DownloadTaskKey,
    val title: String,
    val detail: String,
    val downloadedAt: Long,
    val imageCount: Int,
    val imageBytes: Long,
    val missingImageCount: Int = 0,
    @Transient val owner: Int? = null,
    val accountScoped: Boolean = false,
)
