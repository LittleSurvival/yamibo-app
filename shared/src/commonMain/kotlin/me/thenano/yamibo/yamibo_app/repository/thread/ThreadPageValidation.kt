package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.Logger
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.pageKey
import me.thenano.yamibo.yamibo_app.repository.download.sourceKeys
import me.thenano.yamibo.yamibo_app.repository.servernotice.isMaintenance

/** Reject mismatched pages before publishing any floors or adding them to the PID index. */
fun ThreadPage.isValidThreadPage(
    tid: ThreadId,
    target: PostId? = null,
    page: Int? = null,
    authorId: UserId? = null,
): Boolean {
    return thread.tid == tid && forum.fid == thread.fid && thread.fid.value > 0 &&
        !pagination.isSinglePost && pagination.pageSize > 0 && pagination.page in 1..pagination.totalPages &&
        posts.isNotEmpty() && posts.all { it.pid.value > 0 && it.tid == tid } &&
        (target == null || posts.any { it.pid == target }) &&
        (authorId == null || posts.all { it.author.uid == authorId }) &&
        (page == null || pagination.page == page)
}

fun YamiboResult<ThreadPage>.validatedThreadPage(
    tid: ThreadId,
    target: PostId? = null,
    page: Int? = null,
    authorId: UserId? = null,
): YamiboResult<ThreadPage> = when {
    this !is YamiboResult.Success -> this
    value.isValidThreadPage(tid, target, page, authorId) -> this
    else -> invalidReaderPage()
}

data class ScopedReaderPage(val page: ThreadPage, val author: UserId?)

/** The comic catalog has no author IDs. Only infer a local projection when its account has one unambiguous author. */
suspend fun DownloadRepository.downloadedReaderAuthors(tids: Set<ThreadId>): Map<ThreadId, UserId> {
    if (tids.isEmpty()) return emptyMap()
    return try {
        val projections = mutableMapOf<ThreadId, MutableSet<UserId>>()
        for (group in getDownloadedContentGroups()) {
            for (item in group.items) {
                for (key in item.sourceKeys) {
                    val page = key.pageKey
                    val tid = ThreadId(page.tid)
                    val author = page.authorId?.takeIf { it > 0 } ?: continue
                    if (tid in tids && page.page == 1) projections.getOrPut(tid) { mutableSetOf() } += UserId(author)
                }
            }
        }
        projections.mapNotNull { (tid, ids) -> ids.singleOrNull()?.let { tid to it } }.toMap()
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        Logger.w("Reader", "Could not list offline reader projections", error)
        emptyMap()
    }
}

/** Keep one copy per pin in the display list. Never store this projection in the page or PID caches. */
internal fun ThreadPage.withPinnedReplies(fullPage: ThreadPage = this, author: UserId? = null): ThreadPage {
    if (pagination.page != 1 || fullPage.posts.none { it.isPinned }) return this
    val root = posts.firstOrNull { it.isFirst } ?: return this
    if (fullPage !== this) {
        // Discuz omits pins in its author filter. Only borrow replies from the same thread and author.
        if (root.author.uid != author || !fullPage.isValidThreadPage(thread.tid, page = 1)) return this
        if (fullPage.posts.firstOrNull { it.isFirst && it.author.uid == author }?.pid != root.pid) return this
    }
    val pinned = fullPage.posts.filter { it.isPinned && (author == null || it.author.uid == author) && it.pid != root.pid }
        .distinctBy { it.pid }
    if (pinned.isEmpty()) return this
    val byId = posts.filter { it.number > 0 }.associateBy { it.pid }
    val pins = pinned.map { post ->
        // Floor numbers in the two views are independent. Prefer the local chapter and its offline images.
        byId[post.pid]?.copy(isPinned = true) ?: post.copy(number = 0)
    }
    val pinnedIds = pins.mapTo(mutableSetOf()) { it.pid }
    val ordered = buildList {
        add(root)
        addAll(pins)
        posts.filterTo(this) { it.pid != root.pid && it.pid !in pinnedIds }
    }
    return if (ordered == posts) this else copy(posts = ordered)
}

suspend fun ThreadRepository.readerPageWithPins(
    page: ThreadPage,
    author: UserId?,
    refresh: Boolean = false,
    cacheOnly: Boolean = false,
): ThreadPage {
    if (page.pagination.page != 1) return page
    if (author == null || page.posts.any { it.isPinned }) return page.withPinnedReplies()
    return withContext(Dispatchers.Default) {
        val tid = page.thread.tid
        try {
            val cached = if (refresh) null else getCachedThread(tid, null, 1)
            val full = cached ?: if (cacheOnly) null else when (val result = fetchThread(tid)) {
                is YamiboResult.Success -> result.value
                is YamiboResult.Failure -> if (refresh) getCachedThread(tid, null, 1) else null
                is YamiboResult.ApiFailure -> if (refresh && result.isMaintenance) getCachedThread(tid, null, 1) else null
                else -> null
            }
            if (full == null) page else page.withPinnedReplies(full, author)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Logger.w("Reader", "Could not load pinned replies", error)
            page
        }
    }
}

/** Page numbers in the author's view and the full discussion are independent. */
suspend fun DownloadRepository.getDownloadedReaderPage(
    tid: ThreadId, authorId: UserId?, number: Int, allowFullView: Boolean = false,
): ScopedReaderPage? {
    suspend fun read(author: UserId?) = getDownloadedPage(ThreadPageDownloadKey(tid.value, number, author?.value))
        ?.takeIf { it.isValidThreadPage(tid, page = number, authorId = author) }
        ?.let { ScopedReaderPage(it, author) }
    return read(authorId) ?: if (allowFullView && authorId != null && number == 1) read(null) else null
}

/** findpost locates the page before applying the author filter, so its page is a full-thread index. */
suspend fun ThreadRepository.fetchReaderStartPage(
    tid: ThreadId,
    target: PostId,
    authorId: UserId?,
    initialPage: Int,
    downloadRepository: DownloadRepository? = null,
): YamiboResult<ThreadPage> {
    val indexed = downloadRepository?.downloadedPageForPost(tid, authorId, target) ?: knownPageForPost(tid, authorId, target)
    if (initialPage == 1 && authorId != null && indexed != 1) {
        // A pin on the first page can also have a later, numbered copy in the author's PID index.
        val full = getCachedThread(tid, null, 1)
        if (full != null && full.posts.any { it.isPinned && it.pid == target && it.author.uid == authorId }) {
            val first = downloadRepository?.getDownloadedReaderPage(tid, authorId, 1)?.page ?: getCachedThread(tid, authorId, 1)
            val projected = first?.withPinnedReplies(full, authorId)
            if (projected != null && projected.isValidThreadPage(tid, target, 1, authorId)) {
                return YamiboResult.Success(projected)
            }
        }
    }
    val pageHint = indexed ?: initialPage
    val downloaded = downloadRepository?.getDownloadedPage(ThreadPageDownloadKey(tid.value, pageHint, authorId?.value))
        ?.takeIf { it.isValidThreadPage(tid, target = target, page = pageHint, authorId = authorId) }
    if (downloaded != null) return YamiboResult.Success(downloaded)
    val cached = getCachedThread(tid, authorId, pageHint)?.takeIf {
        it.isValidThreadPage(tid, target, pageHint, authorId)
    }
    if (cached != null) return YamiboResult.Success(cached)
    val fetched = if (authorId != null) {
        // Catalog/history page numbers belong to the author-only view. Reusing a
        // full-thread redirect here poisons that cache and can request a nonexistent page.
        fetchThread(tid, authorId, pageHint)
            .validatedThreadPage(tid, page = pageHint, authorId = authorId)
    } else {
        fetchFindPost(tid, target).validatedThreadPage(tid, target)
    }
    if (fetched is YamiboResult.Success && authorId == null) {
        setCachedThread(tid, null, fetched.value.pagination.page, fetched.value)
    }
    return fetched
}
