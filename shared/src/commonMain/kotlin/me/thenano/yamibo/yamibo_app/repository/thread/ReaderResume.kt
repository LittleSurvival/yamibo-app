package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadEntryType
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository

/** A remote or downloaded snapshot can satisfy the first render without a second page fetch. */
data class TextReaderStart(
    val history: ThreadReadingHistory?,
    val snapshot: ThreadPage? = null,
    val preserveUntilMoved: Boolean = false,
)

suspend fun ReadHistoryRepository.textReaderStart(
    tid: ThreadId,
    type: ThreadEntryType,
    author: UserId?,
    threads: ThreadRepository,
    downloads: DownloadRepository,
    offlineOnly: Boolean = false,
    openingImage: ReadHistoryRepository.ImageReadingHistory? = null,
    fallbackPage: ThreadPageDownloadKey? = null,
    stayOnSelectedPage: Boolean = false,
    loadedPageForPost: ((PostId) -> ThreadPage?)? = null,
): TextReaderStart {
    val own = getPosition(tid, type, author)
    val recent = getLatestTextPosition(tid)
    val image = listOfNotNull(openingImage, getLatestImagePosition(tid))
        .filter { it.threadId == tid && it.anchor != null }.maxByOrNull { it.lastVisitTime }
    val fromImage = image != null && image.lastVisitTime > (recent?.lastVisitTime ?: 0L)
    val imageAnchor = image?.anchor.takeIf { fromImage }
    if (recent == null && imageAnchor == null) return TextReaderStart(own)
    if (!fromImage && recent == own) return TextReaderStart(own)
    if ((image?.lastVisitTime.takeIf { fromImage } ?: recent?.lastVisitTime ?: 0L) <= (own?.lastVisitTime ?: 0L)) {
        return TextReaderStart(own)
    }

    val pid = imageAnchor?.floorPid ?: recent?.postId ?: return TextReaderStart(own)
    val sourceScope = if (fromImage) imageAnchor?.scopeAuthor else recent?.authorId
    val floorAuthor = if (fromImage) imageAnchor?.scopeAuthor else recent?.floorAuthor ?: sourceScope
    if (author != null && floorAuthor != null && author != floorAuthor) return TextReaderStart(own, preserveUntilMoved = true)
    val pageHint = if (author == sourceScope) imageAnchor?.forumPage ?: recent?.page ?: 1
        else own?.takeIf { it.postId == pid }?.page ?: 1
    val visible = loadedPageForPost?.invoke(pid)?.takeIf { it.isValidThreadPage(tid, pid, authorId = author) }
    val located = visible ?: (if (offlineOnly) {
        if (stayOnSelectedPage && fallbackPage != null) downloads.floorOnPage(fallbackPage, tid, author, pid)
        else downloads.locateDownloadedFloor(tid, author, pid, pageHint, fallbackPage)
    } else threads.locateReaderFloor(tid, pid, author, pageHint, downloads))
        ?: return TextReaderStart(own, preserveUntilMoved = true)
    val post = located.posts.first { it.pid == pid }
    val page = located.pageNav?.currentPage ?: 1
    val history = if (fromImage) {
        ThreadReadingHistory(
            threadType = type, threadName = located.thread.title, threadId = tid, threadCover = own?.threadCover,
            lastUpdatedTime = own?.lastUpdatedTime, forumName = located.thread.forum.name, forumId = located.thread.forum.fid,
            authorId = author, page = page, postId = pid, postTitle = post.title, anchorPostId = pid.value.toLong(),
            lastVisitTime = checkNotNull(image).lastVisitTime, floorAuthor = post.author.uid,
            imageSource = imageAnchor?.sourceId, imageOccurrence = imageAnchor?.occurrence,
        )
    } else {
        checkNotNull(recent).copy(threadType = type, authorId = author, page = page,
            firstVisibleItemIndex = null, firstVisibleItemOffset = null)
    }
    return TextReaderStart(history, located, preserveUntilMoved = true)
}

private suspend fun ThreadRepository.locateReaderFloor(
    tid: ThreadId, pid: PostId, author: UserId?, hint: Int, downloads: DownloadRepository,
): ThreadPage? {
    val result = fetchReaderStartPage(tid, pid, author, hint, downloads)
    val first = (result as? YamiboResult.Success)?.value ?: return null
    if (first.posts.any { it.pid == pid }) return first
    if (author == null) return null
    // findpost returns all-floor pagination. Search only this author's pages when no verified map exists.
    for (page in 1..(first.pageNav?.totalPages ?: 1)) {
        if (page == (first.pageNav?.currentPage ?: 1)) continue
        val local = downloads.getDownloadedReaderPage(tid, author, page)?.page ?: getCachedThread(tid, author, page)
        val snapshot = local ?: (fetchThread(tid, author, page) as? YamiboResult.Success)?.value ?: return null
        if (snapshot.isValidThreadPage(tid, pid, page, author)) return snapshot
    }
    return null
}

// Older download folders may contain valid pages that predate the PID index.
// Search only pages of this thread in the requested projection, and stop on the first match.
private suspend fun DownloadRepository.locateDownloadedFloor(tid: ThreadId, author: UserId?, pid: PostId,
    hint: Int, fallback: ThreadPageDownloadKey?): ThreadPage? {
    val checked = mutableSetOf<Int>()
    suspend fun read(number: Int): ThreadPage? {
        if (!checked.add(number)) return null
        val page = getDownloadedReaderPage(tid, author, number)?.page ?: return null
        return page.takeIf { it.posts.any { post -> post.pid == pid } }
    }
    val indexed = downloadedPageForPost(tid, author, pid)
    if (indexed != null) read(indexed)?.let { return it }
    read(hint)?.let { return it }
    if (fallback == null) return null
    for (number in listedReaderPages(tid, author)) {
        read(number)?.let { return it }
    }
    if (fallback.authorId == author?.value) return null
    return floorOnPage(fallback, tid, author, pid)
}

private suspend fun DownloadRepository.floorOnPage(key: ThreadPageDownloadKey, tid: ThreadId, author: UserId?, pid: PostId): ThreadPage? {
    if (key.tid != tid.value) return null
    val page = getDownloadedReaderPage(tid, key.authorId?.let(::UserId), key.page)?.page ?: return null
    if (page.posts.none { it.pid == pid && (author == null || it.author.uid == author) }) return null
    return if (author == null || key.authorId == author.value) page else page.copy(posts = page.posts.filter { it.author.uid == author })
}

// Legacy writes may reuse the same millisecond as a precise position. Never attach that older detail to the new row.
internal fun Database.storeTextPositionDetail(tid: Long, type: String, scope: Long, origin: String,
    at: Long, author: Long?, source: String?, occurrence: Long?) {
    if (author == null) readingHistoryQueries.clearTextAnchorAt(tid, type, scope, origin, at)
    else readingHistoryQueries.saveTextAnchor(tid, type, scope, origin, at, author, source, occurrence)
}

internal fun Database.storeImagePositionDetail(pid: Long, at: Long, floor: Long?, source: String?,
    occurrence: Long?, page: Long?, author: Long?) {
    if (floor != null && source != null && occurrence != null && page != null) {
        imageReadingHistoryQueries.saveAnchor(pid, at, floor, source, occurrence, page, author)
    } else {
        imageReadingHistoryQueries.clearAnchorAt(pid, at)
    }
}
