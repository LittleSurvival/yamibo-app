package me.thenano.yamibo.yamibo_app.thread.reader.components.manga

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.page.ComicChapter
import io.github.littlesurvival.dto.page.ComicImage
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.download.DownloadTaskKey
import me.thenano.yamibo.yamibo_app.repository.download.RssMangaChapterDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.TagMangaChapterDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey
import me.thenano.yamibo.yamibo_app.repository.thread.fetchChapterImages
import me.thenano.yamibo.yamibo_app.repository.thread.getDownloadedReaderPage
import me.thenano.yamibo.yamibo_app.repository.thread.isValidThreadPage
import me.thenano.yamibo.yamibo_app.repository.thread.positionOf
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageSourceId
import me.thenano.yamibo.yamibo_app.repository.thread.readerImages
import me.thenano.yamibo.yamibo_app.thread.reader.components.thread.ReaderWriteReceipts
import kotlin.concurrent.Volatile

/** One forum page of images, or one complete catalog chapter. */
internal data class MangaSegment(
    val tid: ThreadId, val page: Int, val pageCount: Int, val author: UserId?,
    val images: List<String>, val floors: List<ComicImage>, val postId: PostId?,
    val catalogPage: Int, val chapters: List<ComicChapter>, val downloadedChapter: Boolean,
)

/** A v2 chapter contains all its image pages. Legacy archives may contain only the first forum page. */
private suspend fun downloadedMangaSegment(
    tid: ThreadId, author: UserId?, key: DownloadTaskKey, catalogPage: Int, chapters: List<ComicChapter>,
    downloads: DownloadRepository, threads: ThreadRepository, offline: Boolean, allowLegacy: Boolean = true,
): MangaSegment? {
    val images = when (key) {
        is TagMangaChapterDownloadKey -> downloads.getTagMangaChapterImages(key)
        is RssMangaChapterDownloadKey -> downloads.getRssMangaChapterImages(key)
        else -> null
    }
    if (images.isNullOrEmpty()) return null
    val chapter = when (key) {
        is TagMangaChapterDownloadKey -> downloads.getTagMangaManifest(key)?.chapterImages
        is RssMangaChapterDownloadKey -> downloads.getRssMangaManifest(key)?.chapterImages
        else -> null
    }.orEmpty()
    if (chapter.isNotEmpty()) {
        if (chapter.size != images.size) return null
        val floors = chapter.zip(images) { image, uri -> image.copy(url = uri) }
        return MangaSegment(tid, 1, 1, null, images, floors, floors.first().pid, catalogPage, chapters, true)
    }
    if (!allowLegacy) return null
    val local = downloads.getDownloadedReaderPage(tid, author, 1, allowFullView = true)
    val scope = if (local != null) local.author else author
    return withContext(Dispatchers.Default) {
        val page = local?.page ?: if (offline) null else threads.getCachedThread(tid, scope, 1)
            ?.takeIf { it.isValidThreadPage(tid, page = 1, authorId = scope) }
        val floors = page?.readerImages(author).orEmpty().takeIf { rows ->
            rows.size == images.size && rows.indices.all { rows[it].url == images[it] || readerImageSourceId(rows[it].url) == readerImageSourceId(images[it]) }
        }.orEmpty()
        MangaSegment(tid, 1, page?.pagination?.totalPages ?: 1, scope, images, floors,
            page?.posts?.firstOrNull()?.pid, catalogPage, chapters, true)
    }
}

/** Keep the API's image pagination out of the forum page index used by the text reader. */
internal suspend fun loadCatalogMangaSegment(
    tid: ThreadId, author: UserId?, key: DownloadTaskKey, catalogPage: Int, chapters: List<ComicChapter>,
    downloads: DownloadRepository, threads: ThreadRepository, offline: Boolean,
    allowLegacy: Boolean = true, forceNetwork: Boolean = false, fromEnd: Boolean = false,
): YamiboResult<MangaSegment?> {
    if (!forceNetwork || offline) {
        val local = downloadedMangaSegment(tid, author, key, catalogPage, chapters, downloads, threads, offline, allowLegacy)
        if (local != null || offline) return YamiboResult.Success(local)
    }
    return threads.fetchChapterImages(tid, author, reverse = fromEnd).mapSuccess { images ->
        MangaSegment(tid, 1, 1, null, images.map { it.url }, images, images.firstOrNull()?.pid,
            catalogPage, chapters, false)
    }
}

internal suspend fun loadMangaSegment(
    thread: ComicChapter, catalogPage: Int, chapters: List<ComicChapter>, author: UserId?,
    firstPage: Int, fromEnd: Boolean, forward: Boolean, newThread: Boolean,
    sourceAuthor: UserId?, tagId: TagId?, subscriptionId: Long?, offline: Boolean,
    downloads: DownloadRepository, threads: ThreadRepository,
    errorMessage: suspend (YamiboResult<*>) -> String,
    awaitFurtherPages: suspend () -> Unit = {},
): MangaSegment? {
    val tid = thread.tid
    var page = firstPage
    var seekLast = fromEnd
    var scope = sourceAuthor
    var archivedFirstPage: MangaSegment? = null
    if (newThread) {
        val key = when {
            tagId != null -> TagMangaChapterDownloadKey(tagId.value, tid.value, author?.value)
            subscriptionId != null -> RssMangaChapterDownloadKey(subscriptionId, tid.value, author?.value)
            else -> null
        }
        val stored = key?.let {
            val result = loadCatalogMangaSegment(tid, author, it, catalogPage, chapters, downloads, threads,
                offline, fromEnd = fromEnd)
            if (result !is YamiboResult.Success) error(errorMessage(result))
            result.value
        }
        if (stored != null) {
            if (stored.images.isEmpty()) return null
            if (!seekLast || stored.pageCount == 1) return stored
            archivedFirstPage = stored
            page = stored.pageCount
            scope = stored.author
            seekLast = false
        }
    }
    while (true) {
        if (page == 1 && archivedFirstPage != null) return archivedFirstPage
        val local = downloads.getDownloadedReaderPage(tid, scope, page, allowFullView = newThread && page == 1)
        if (local != null) scope = local.author
        val cached = local?.page ?: if (offline) null else withContext(Dispatchers.Default) {
            threads.getCachedThread(tid, scope, page)?.takeIf { it.isValidThreadPage(tid, page = page, authorId = scope) }
        }
        val body = cached ?: run {
            if (offline) error(i18n("此話尚無可離線閱讀的圖片"))
            val openerOnly = newThread && page == 1 && scope == null && tagId == null && subscriptionId == null
            when (val result = threads.fetchThread(tid, scope, page, openerOnly = openerOnly)) {
                is YamiboResult.Success -> result.value.takeIf { it.isValidThreadPage(tid, page = page, authorId = scope) }
                    ?: error(i18n("載入失敗，請重試"))
                else -> error(errorMessage(result))
            }
        }
        scope = body.pagination.authorId
        val last = body.pagination.totalPages
        if (seekLast && page < last) {
            page = last
            seekLast = false
            continue
        }
        val floors = withContext(Dispatchers.Default) { body.readerImages(author) }
        if (floors.isNotEmpty()) return MangaSegment(tid, page, last, scope, floors.map { it.url }, floors,
            body.posts.firstOrNull()?.pid, catalogPage, chapters, false)
        page += if (forward) 1 else -1
        if (page !in 1..last) return null
        awaitFurtherPages()
    }
}

/** Catalog indices include the former leading card. Preserve the scroll offset across anchor moves. */
internal data class MangaRestorePosition(val page: Int, val firstIndex: Int, val offset: Int)

internal fun ReadHistoryRepository.AnyReadingHistory.mangaRestorePosition(
    floors: List<ComicImage>,
    count: Int,
    catalog: Boolean,
    archiveIndex: Int? = null,
): MangaRestorePosition? {
    val rawPage: Int
    val first: Int?
    val offset: Int?
    when (this) {
        is ReadHistoryRepository.TagMangaReadingHistory -> {
            rawPage = threadImagePageIndex
            first = firstVisibleItemIndex
            offset = firstVisibleItemOffset
        }
        is ReadHistoryRepository.RssSearchReadingHistory -> {
            rawPage = threadImagePageIndex
            first = firstVisibleItemIndex
            offset = firstVisibleItemOffset
        }
        is ReadHistoryRepository.ImageReadingHistory -> {
            rawPage = archiveIndex ?: anchor?.let(floors::positionOf) ?: pageIndex
            first = firstVisibleItemIndex
            offset = firstVisibleItemOffset
        }
        else -> return null
    }
    val last = (count - 1).coerceAtLeast(0)
    val page = rawPage.coerceIn(0, last)
    val shift = if (this is ReadHistoryRepository.ImageReadingHistory && anchor != null) page - pageIndex else 0
    val index = first?.minus(if (catalog) 1 else 0)?.plus(shift) ?: page
    return MangaRestorePosition(page, if (archiveIndex == null) index else index.coerceIn(0, last), offset ?: 0)
}

/** The last captured position is available immediately to a mode switch, before it becomes durable. */
internal class MangaHistoryWrites {
    private val receipts = ReaderWriteReceipts<Long>()
    private var newestAttempt = Long.MIN_VALUE
    @Volatile private var completed = Long.MIN_VALUE

    fun saved(observedAt: Long) = completed == observedAt

    /** Called under the shared manga history mutex. Never replay a late job over a newer observation. */
    suspend fun commit(observedAt: Long, write: suspend ReaderWriteReceipts.Attempt.() -> Unit) {
        if (observedAt < newestAttempt || saved(observedAt)) return
        newestAttempt = observedAt
        receipts.write(observedAt, write)
        completed = observedAt
    }
}

internal sealed interface MangaPageLoad {
    data class Page(val body: ThreadPage?, val author: UserId?) : MangaPageLoad
    data class RetryOffline(val key: ThreadPageDownloadKey) : MangaPageLoad
}

/** Keep findpost's full-thread numbering separate from author-only and offline pagination. */
internal suspend fun loadOpeningMangaPage(
    threads: ThreadRepository,
    downloads: DownloadRepository,
    tid: ThreadId,
    author: UserId?,
    page: Int,
    linkedPost: PostId?,
    allowFullView: Boolean,
    offlineOnly: Boolean,
    fallback: ThreadPageDownloadKey?,
    forceNetwork: Boolean,
    openerOnly: Boolean,
    onFailure: suspend (YamiboResult<*>) -> Unit,
): MangaPageLoad {
    suspend fun fetch(scope: UserId?): ThreadPage? {
        val result = threads.fetchThread(tid, scope, page, openerOnly = openerOnly && scope == null && linkedPost == null)
        if (result is YamiboResult.Success) return result.value
        onFailure(result)
        return null
    }
    if (linkedPost != null) {
        val cached = withContext(Dispatchers.Default) { threads.getCachedThread(tid, null, page) }
        val body = cached ?: if (offlineOnly) null else fetch(null)
        return MangaPageLoad.Page(body, null)
    }
    if (!forceNetwork) {
        val local = downloads.getDownloadedReaderPage(tid, author, page, allowFullView)
        if (local != null) return MangaPageLoad.Page(local.page, local.author)
    }
    if (offlineOnly) {
        if (fallback != null && fallback.tid == tid.value && (page != fallback.page || author?.value != fallback.authorId)) {
            return MangaPageLoad.RetryOffline(fallback)
        }
        return MangaPageLoad.Page(null, author)
    }
    val cached = if (forceNetwork) null else withContext(Dispatchers.Default) {
        threads.getCachedThread(tid, author, page)
    }
    val body = cached ?: fetch(author)
    return MangaPageLoad.Page(body, body?.pagination?.authorId ?: author)
}
