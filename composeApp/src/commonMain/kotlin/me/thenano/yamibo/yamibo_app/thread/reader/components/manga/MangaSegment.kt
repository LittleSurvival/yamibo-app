package me.thenano.yamibo.yamibo_app.thread.reader.components.manga

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.download.RssMangaChapterDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.TagMangaChapterDownloadKey
import me.thenano.yamibo.yamibo_app.repository.thread.ReaderImage
import me.thenano.yamibo.yamibo_app.repository.thread.getDownloadedReaderPage
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageSourceId
import me.thenano.yamibo.yamibo_app.repository.thread.readerImages
import me.thenano.yamibo.yamibo_app.repository.thread.isValidThreadPage

/** One forum page of images, or a complete legacy downloaded chapter. */
internal data class MangaSegment(
    val tid: ThreadId, val page: Int, val pageCount: Int, val author: UserId?,
    val images: List<String>, val floors: List<ReaderImage>, val postId: PostId?,
    val catalogPage: Int, val chapters: List<ThreadSummary>, val downloadedChapter: Boolean,
)

/** A tag/RSS chapter archive stores images from the first forum page. Older archives may omit the source page. */
internal suspend fun downloadedMangaSegment(
    tid: ThreadId, author: UserId?, images: List<String>, catalogPage: Int, chapters: List<ThreadSummary>,
    downloads: DownloadRepository, threads: ThreadRepository, offline: Boolean,
): MangaSegment {
    val local = downloads.getDownloadedReaderPage(tid, author, 1, allowFullView = true)
    val scope = if (local != null) local.author else author
    return withContext(Dispatchers.Default) {
        val page = local?.page ?: if (offline) null else threads.getCachedThread(tid, scope, 1)
            ?.takeIf { it.isValidThreadPage(tid, page = 1, authorId = scope) }
        val floors = page?.readerImages(author).orEmpty().takeIf { rows ->
            rows.size == images.size && rows.indices.all { rows[it].url == images[it] || rows[it].sourceId == readerImageSourceId(images[it]) }
        }.orEmpty()
        MangaSegment(tid, 1, page?.pageNav?.totalPages ?: 1, scope, images, floors,
            page?.posts?.firstOrNull()?.pid, catalogPage, chapters, true)
    }
}

internal suspend fun loadMangaSegment(
    thread: ThreadSummary, catalogPage: Int, chapters: List<ThreadSummary>,
    firstPage: Int, fromEnd: Boolean, forward: Boolean, newThread: Boolean,
    sourceAuthor: UserId?, tagId: TagId?, subscriptionId: Long?, offline: Boolean,
    downloads: DownloadRepository, threads: ThreadRepository,
    errorMessage: suspend (YamiboResult<*>) -> String,
    awaitFurtherPages: suspend () -> Unit = {},
): MangaSegment? {
    val tid = thread.tid
    val author = thread.author?.uid
    var page = firstPage
    var seekLast = fromEnd
    var scope = sourceAuthor
    var archivedFirstPage: MangaSegment? = null
    if (newThread) {
        val files = when {
            tagId != null -> downloads.getTagMangaChapterImages(TagMangaChapterDownloadKey(tagId.value, tid.value, author?.value))
            subscriptionId != null -> downloads.getRssMangaChapterImages(RssMangaChapterDownloadKey(subscriptionId, tid.value, author?.value))
            else -> null
        }
        if (!files.isNullOrEmpty()) {
            val stored = downloadedMangaSegment(tid, author, files, catalogPage, chapters, downloads, threads, offline)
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
            when (val result = threads.fetchThread(tid, scope, page)) {
                is YamiboResult.Success -> result.value.takeIf { it.isValidThreadPage(tid, page = page, authorId = scope) }
                    ?: error(i18n("載入失敗，請重試"))
                else -> error(errorMessage(result))
            }
        }
        val last = body.pageNav?.totalPages ?: page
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
