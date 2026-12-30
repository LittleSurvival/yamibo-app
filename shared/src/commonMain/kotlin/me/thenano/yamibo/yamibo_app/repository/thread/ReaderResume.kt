package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.query.FindPostQuery
import io.github.littlesurvival.dto.query.PostCommentListQuery
import io.github.littlesurvival.dto.query.ThreadOrder
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadEntryType
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey

/** A remote or downloaded snapshot can satisfy the first render without a second page fetch. */
data class TextReaderStart(
    val history: ThreadReadingHistory?,
    val snapshot: ThreadPage? = null,
    val preserveUntilMoved: Boolean = false,
) {
    fun pageNumber(initialPage: Int): Int =
        snapshot?.pagination?.page ?: history?.page ?: initialPage
}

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
    val page = located.pagination.page
    val history = if (fromImage) {
        ThreadReadingHistory(
            threadType = type, threadName = located.thread.title, threadId = tid, threadCover = own?.threadCover,
            lastUpdatedTime = own?.lastUpdatedTime, forumName = located.forum.name, forumId = located.forum.fid,
            authorId = author, page = page, postId = pid, postTitle = post.title, anchorPostId = pid.value.toLong(),
            lastVisitTime = image.lastVisitTime, floorAuthor = post.author.uid,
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
    for (page in 1..first.pagination.totalPages) {
        if (page == first.pagination.page) continue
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

/** Re-read comments only after the server has returned a newly visible floor.
 * A failed comment read should not hide the refreshed post. The action menu can retry it.
 */
suspend fun ThreadRepository.withUnlockedComments(page: ThreadPage, pid: PostId): ThreadPage {
    val post = page.posts.firstOrNull { it.pid == pid && it.isReadable() } ?: return page
    val result = fetchPostComments(PostCommentListQuery(post.tid, pid))
    if (result !is YamiboResult.Success) return page
    val refreshed = post.copy(
        comments = result.value.comments,
        commentCount = result.value.pagination.total ?: maxOf(result.value.comments.size, post.commentCount),
    )
    return page.copy(posts = page.posts.map { if (it.pid == pid) refreshed else it })
}

/** Resolves a reader request without observing Compose state or committing any UI changes. */
class TextReaderPageLoader(
    private val tid: ThreadId,
    private val threadType: ThreadEntryType,
    private val authorId: UserId?,
    private val initialPage: Int,
    private val targetPid: PostId?,
    private val offlineOnly: Boolean,
    private val offlinePage: ThreadPageDownloadKey?,
    private val fromModeSwitch: Boolean,
    private val catalogTagId: TagId?,
    private val catalogRssSubscriptionId: Long?,
    private val openingImage: ReadHistoryRepository.ImageReadingHistory?,
    private val threadHistoryOrigin: ReadHistoryRepository.ThreadHistoryOrigin,
    private val readHistoryRepo: ReadHistoryRepository,
    private val downloadRepository: DownloadRepository,
    private val threadRepository: ThreadRepository,
    private val viewQuery: ThreadQuery? = null,
) {
    suspend fun downloadedPage(page: Int): ThreadPage? {
        if (viewQuery != null) return null
        suspend fun local(key: ThreadPageDownloadKey) = if (key.tid == tid.value) {
            downloadRepository.getDownloadedReaderPage(tid, key.authorId?.let(::UserId), page)?.page
        } else null
        val preferred = ThreadPageDownloadKey(tid.value, page, authorId?.value)
        val original = offlinePage?.copy(page = page)
        val downloaded = if (fromModeSwitch) {
            local(preferred) ?: original?.takeIf { it != preferred }?.let { local(it) }
        } else local(original ?: preferred)
        if (downloaded == null) return null
        if (authorId == null) return downloaded.takeIf { it.posts.isNotEmpty() }
        val visible = downloaded.posts.filter { it.author.uid == authorId }
        return downloaded.copy(posts = visible).takeIf { visible.isNotEmpty() }
    }

    fun cachedPage(page: Int) = if (viewQuery != null) null else threadRepository.getCachedThread(tid, authorId, page)
        ?.takeIf { it.isValidThreadPage(tid, page = page, authorId = authorId) }

    suspend fun displayPage(page: ThreadPage, refresh: Boolean = false, cacheOnly: Boolean = false): ThreadPage {
        if (viewQuery != null) return page
        if (threadType != ThreadEntryType.Novel || offlineOnly) return page.withPinnedReplies()
        return threadRepository.readerPageWithPins(page, authorId, refresh, cacheOnly)
    }

    /** Filtered and single-post pages never share normal pagination, pins, downloads or cache keys. */
    suspend fun fetchPage(page: Int): YamiboResult<ThreadPage> {
        if (viewQuery != null) {
            return threadRepository.fetchThread(viewQuery.copy(page = page)).mapSuccess { data ->
                if (viewQuery.postId == null) data
                else data.copy(pagination = data.pagination.copy(page = 1, totalPages = 1, totalPosts = 1))
            }
        }
        return threadRepository.fetchThread(tid, authorId, page)
            .validatedThreadPage(tid, page = page, authorId = authorId)
    }

    suspend fun readPage(page: Int, snapshot: ThreadPage? = null, anchor: PostId? = targetPid): YamiboResult<ThreadPage> {
        if (viewQuery != null) return fetchPage(page)
        val local = snapshot?.takeIf { it.isValidThreadPage(tid, page = page, authorId = authorId) }
            ?: downloadedPage(page)
        if (local == null && offlineOnly) return YamiboResult.Failure("這一頁尚未下載")
        val available = local ?: cachedPage(page)
        if (available != null) {
            // A normal local read should not wait for the network. A saved pin may need the full first page.
            val needPin = anchor != null && available.posts.none { it.pid == anchor }
            return YamiboResult.Success(displayPage(available, cacheOnly = !needPin))
        }
        return fetchPage(page).mapSuccess { displayPage(it) }
    }

    suspend fun readOpeningPage(
        visiblePages: Map<Int, ThreadPage>,
        pageByPid: Map<Long, Int>,
    ): Pair<TextReaderStart, YamiboResult<ThreadPage>> {
        if (viewQuery != null) {
            val result = if (targetPid != null && viewQuery.postId == null) {
                val descending = viewQuery.reverse || viewQuery.orderType == ThreadOrder.Descending
                threadRepository.fetchFindPost(FindPostQuery(targetPid, tid, authorId, descending))
            } else fetchPage(viewQuery.page)
            return TextReaderStart(null, (result as? YamiboResult.Success)?.value) to result
        }
        val start = if (targetPid == null) {
            val direct = readHistoryRepo.textReaderStart(tid, threadType, authorId, threadRepository, downloadRepository,
                offlineOnly, openingImage, fallbackPage = offlinePage, stayOnSelectedPage = !fromModeSwitch,
                loadedPageForPost = { pid -> visiblePages[pageByPid[pid.value.toLong()]] })
            if (fromModeSwitch || offlinePage == null || direct.history?.page == offlinePage.page) direct
            else direct.copy(history = null)
        } else {
            val history = when (threadHistoryOrigin) {
                ReadHistoryRepository.ThreadHistoryOrigin.TagCatalog -> catalogTagId
                    ?.let { readHistoryRepo.getTagCatalogThreadHistoryPosition(it) }
                    ?.takeIf { it.threadId == tid && it.postId == targetPid }?.toThreadReadingHistory()
                ReadHistoryRepository.ThreadHistoryOrigin.RssCatalog -> catalogRssSubscriptionId
                    ?.let { readHistoryRepo.getRssCatalogThreadHistoryPosition(it) }
                    ?.takeIf { it.threadId == tid && it.postId == targetPid }?.toThreadReadingHistory()
                ReadHistoryRepository.ThreadHistoryOrigin.Direct -> null
            }?.takeIf { fromModeSwitch || offlinePage == null || offlinePage.page == it.page }
            val hint = history?.page ?: initialPage
            val snapshot = if (offlineOnly) {
                val number = downloadRepository.downloadedPageForPost(tid, authorId, targetPid) ?: hint
                downloadRepository.getDownloadedPage(ThreadPageDownloadKey(tid.value, number, authorId?.value))
            } else {
                val result = threadRepository.fetchReaderStartPage(tid, targetPid, authorId, hint, downloadRepository)
                // Never substitute an unrelated floor if the requested post failed to resolve.
                if (result !is YamiboResult.Success) return TextReaderStart(history) to result
                result.value
            }
            TextReaderStart(history, snapshot)
        }
        val number = start.pageNumber(initialPage)
        return start to readPage(number, start.snapshot ?: visiblePages[number], targetPid ?: start.history?.postId)
    }

    private fun ReadHistoryRepository.TagCatalogReadingHistory.toThreadReadingHistory(): ThreadReadingHistory {
        return ThreadReadingHistory(
            threadType = ThreadEntryType.Normal,
            threadName = threadTitle,
            threadId = threadId,
            threadCover = coverUrl,
            lastUpdatedTime = null,
            forumName = null,
            forumId = null,
            authorId = authorId,
            page = threadPage,
            postId = postId,
            postTitle = postTitle,
            anchorPostId = anchorPostId,
            anchorPostRatio = anchorPostRatio,
            anchorBlockId = anchorBlockId,
            anchorBlockType = anchorBlockType,
            anchorBlockRatio = anchorBlockRatio,
            globalScrollY = null,
            viewportHeight = viewportHeight,
            firstVisibleItemIndex = firstVisibleItemIndex,
            firstVisibleItemOffset = firstVisibleItemOffset,
            historyOrigin = ReadHistoryRepository.ThreadHistoryOrigin.TagCatalog,
            lastVisitTime = lastVisitTime,
        )
    }

    private fun ReadHistoryRepository.RssCatalogReadingHistory.toThreadReadingHistory(): ThreadReadingHistory {
        return ThreadReadingHistory(
            threadType = ThreadEntryType.Normal,
            threadName = threadTitle,
            threadId = threadId,
            threadCover = coverUrl,
            lastUpdatedTime = null,
            forumName = null,
            forumId = null,
            authorId = authorId,
            page = threadPage,
            postId = postId,
            postTitle = postTitle,
            anchorPostId = anchorPostId,
            anchorPostRatio = anchorPostRatio,
            anchorBlockId = anchorBlockId,
            anchorBlockType = anchorBlockType,
            anchorBlockRatio = anchorBlockRatio,
            globalScrollY = null,
            viewportHeight = viewportHeight,
            firstVisibleItemIndex = firstVisibleItemIndex,
            firstVisibleItemOffset = firstVisibleItemOffset,
            historyOrigin = ReadHistoryRepository.ThreadHistoryOrigin.RssCatalog,
            lastVisitTime = lastVisitTime,
        )
    }
}

/** A catalog row and its matching image anchor must belong to the same visit and author. */
data class CatalogImageStart(
    val catalog: ReadHistoryRepository.AnyReadingHistory? = null,
    val image: ReadHistoryRepository.ImageReadingHistory? = null,
    val resetAt: Long? = null,
)

suspend fun ReadHistoryRepository.catalogImageStart(
    tid: ThreadId,
    author: UserId?,
    tagId: TagId?,
    rssSubscriptionId: Long?,
    unreadRequestedAt: Long?,
    readResetTime: suspend () -> Long?,
): CatalogImageStart {
    val catalog = when {
        tagId != null -> getTagMangaReaderModeHistoryPosition(tagId)?.takeIf { it.threadId == tid }
        rssSubscriptionId != null -> getRssSearchReaderModeHistoryPosition(rssSubscriptionId)?.takeIf { it.threadId == tid }
        else -> null
    }
    fun compatible(position: ReadHistoryRepository.ImageReadingHistory): Boolean {
        val scope = position.anchor?.scopeAuthor
        return position.anchor != null && (scope == null || author == null || scope == author)
    }
    val exact = catalog?.let { getImagePositionAt(tid, it.lastVisitTime) }?.takeIf(::compatible)
    val image = exact ?: getLatestImagePosition(tid)?.takeIf {
        catalog == null || it.lastVisitTime >= catalog.lastVisitTime && compatible(it)
    }
    val cutoff = listOfNotNull(unreadRequestedAt, readResetTime()).maxOrNull()
    return CatalogImageStart(
        catalog?.takeIf { cutoff == null || it.lastVisitTime > cutoff },
        image?.takeIf { cutoff == null || it.lastVisitTime > cutoff },
        cutoff,
    )
}
