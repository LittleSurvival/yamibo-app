package me.thenano.yamibo.yamibo_app.repository.inapplinknavigation

import io.github.littlesurvival.YamiboForum
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.query.FindPostQuery
import io.github.littlesurvival.dto.query.ThreadOrder
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import io.ktor.http.Url
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.InAppLinkNavigationRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.settings.ForumReadingMode
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageUrls

class DefaultInAppLinkNavigationRepository(
    private val threadRepository: ThreadRepository,
    private val currentUid: () -> Int = { 0 },
    private val readingMode: (ForumId) -> ForumReadingMode,
) : InAppLinkNavigationRepository {
    override suspend fun resolve(
        url: String,
        context: InAppLinkContext,
        onProgress: (String) -> Unit,
    ): InAppLinkResolveResult {
        onProgress(i18n("解析連結"))
        val normalized = normalizeYamiboUrl(url)
        val link = yamiboLink(normalized)
            ?: return InAppLinkResolveResult.Resolved(InAppLinkTarget.WebOnlyTarget(normalized))
        resolveSdkLink(link, currentUid())?.let { return InAppLinkResolveResult.Resolved(it) }
        val action = link.linkAction()
        val params = link.parameters
        val pid = params.id("pid") ?: link.fragment.takeIf { it.startsWith("pid") }
            ?.removePrefix("pid")?.toIntOrNull()?.takeIf { it > 0 }
        if (action == "findpost" || (action == "viewthread" && pid != null)) {
            if (pid == null) return unsupported(normalized, "missing pid")
            return resolveFindPost(link, PostId(pid), context, onProgress)
        }
        val target = when (action) {
            "forumdisplay" -> {
                val slug = forumPath.matchEntire(link.encodedPath)
                val fid = params.id("fid") ?: slug?.groupValues?.get(1)?.toIntOrNull()
                    ?: return unsupported(normalized, "missing fid")
                val forum = ForumId(fid)
                val page = params.id("page") ?: slug?.groupValues?.get(2)?.toIntOrNull()
                InAppLinkTarget.ForumTarget(forum, YamiboForum.toForumName(forum), page)
            }
            "viewthread" -> {
                val tid = link.threadId() ?: return unsupported(normalized, "missing tid")
                val current = context.takeIf { it.currentTid == tid }
                InAppLinkTarget.ForumThreadTarget(
                    tid, current?.currentTitle ?: "Thread ${tid.value}",
                    current?.currentFid ?: params.id("fid")?.let(::ForumId),
                    current?.currentAuthorId, link.threadPage(),
                )
            }
            "space" -> {
                val uid = params.id("uid") ?: spacePath.matchEntire(link.encodedPath)?.groupValues?.get(1)?.toIntOrNull()
                    ?: return unsupported(normalized, "missing uid")
                InAppLinkTarget.UserSpaceTarget(UserId(uid))
            }
            "blog" -> {
                val slug = blogPath.matchEntire(link.encodedPath)
                val blogId = params.id("id") ?: params.id("blogid") ?: slug?.groupValues?.get(2)?.toIntOrNull()
                    ?: return unsupported(normalized, "missing blog id")
                val uid = params.id("uid") ?: slug?.groupValues?.get(1)?.toIntOrNull()
                InAppLinkTarget.BlogReaderTarget(BlogId(blogId), uid?.let(::UserId))
            }
            else -> InAppLinkTarget.WebOnlyTarget(normalized)
        }
        return InAppLinkResolveResult.Resolved(target)
    }

    private suspend fun resolveFindPost(
        link: Url,
        pid: PostId,
        context: InAppLinkContext,
        onProgress: (String) -> Unit,
    ): InAppLinkResolveResult {
        onProgress(i18n("讀取 findpost 定位頁"))
        val requested = (link.parameters.id("ptid") ?: link.parameters.id("tid"))?.let(::ThreadId) ?: link.threadId()
        val author = link.parameters.id("authorid")?.let(::UserId)
        val reverse = link.parameters["ordertype"] == "1"
        val result = threadRepository.fetchFindPost(FindPostQuery(pid, requested, author, reverse))
        val fullPage = when (result) {
            is YamiboResult.Success -> result.value
            else -> return InAppLinkResolveResult.Failed(InAppLinkTarget.WebOnlyTarget(link.toString()), result.message())
        }
        val tid = fullPage.thread.tid
        val targetContext = context.takeIf { it.currentTid == tid }

        val currentPage = fullPage.pagination.page
        val title = fullPage.thread.title.ifBlank { targetContext?.currentTitle ?: "Thread ${tid.value}" }
        val forumId = fullPage.forum.fid
        onProgress(i18n("判斷討論區類型"))

        if (author != null || reverse) {
            return InAppLinkResolveResult.Resolved(InAppLinkTarget.ThreadReaderTarget(
                tid, title, ReadHistoryRepository.ThreadEntryType.Normal, author, currentPage, pid,
                ThreadQuery(tid, currentPage, author, orderType = if (reverse) ThreadOrder.Descending else ThreadOrder.Ascending),
            ))
        }
        threadRepository.setCachedThread(tid, null, currentPage, fullPage)
        val mode = readingMode(forumId)
        if (mode != ForumReadingMode.Novel) {
            val post = fullPage.posts.firstOrNull { it.pid == pid }
            if (mode == ForumReadingMode.SmartComic && post != null && post.readerImageUrls().isNotEmpty()) {
                val author = fullPage.thread.author
                if (author.uid.value > 0 && author.uid == post.author.uid) {
                    return InAppLinkResolveResult.Resolved(InAppLinkTarget.SmartComicPostTarget(fullPage.thread, currentPage, pid))
                }
            }
            return InAppLinkResolveResult.Resolved(InAppLinkTarget.ThreadReaderTarget(
                tid, title, ReadHistoryRepository.ThreadEntryType.Normal, initialPage = currentPage, targetPid = pid,
            ))
        }

        onProgress(i18n("取得小說作者資訊"))
        val authorId = fullPage.thread.author.uid.takeIf { it.value > 0 } ?: targetContext?.currentAuthorId
            ?: return InAppLinkResolveResult.Failed(InAppLinkTarget.WebOnlyTarget(link.toString()), "missing author id")
        val targetPost = fullPage.posts.firstOrNull { it.pid == pid }
            ?: return InAppLinkResolveResult.Failed(
                InAppLinkTarget.NovelDetailTarget(tid, title, authorId, i18n("無法精準定位，已開啟小說頁")),
                "target post not found",
            )

        return if (targetPost.author.uid == authorId) {
            resolveNovelAuthorPost(tid, title, authorId, pid, onProgress)
        } else {
            resolveNovelCommentPost(tid, title, authorId, pid, currentPage, fullPage, onProgress)
        }
    }

    private suspend fun resolveNovelAuthorPost(
        tid: ThreadId,
        title: String,
        authorId: UserId,
        pid: PostId,
        onProgress: (String) -> Unit,
    ): InAppLinkResolveResult {
        onProgress(i18n("尋找作者正文位置"))
        val firstReverse = when (val result = threadRepository.fetchThread(tid, authorId, page = 1, reverse = true)) {
            is YamiboResult.Success -> result.value
            else -> return InAppLinkResolveResult.Failed(
                InAppLinkTarget.NovelDetailTarget(tid, title, authorId, i18n("無法精準定位，已開啟小說頁")),
                result.message(),
            )
        }
        val pagination = firstReverse.pagination
        // Reverse pages pin the opener outside the reply limit. Forward pages count it as a post.
        val forwardPages = 1 + (pagination.totalPosts - 1) / pagination.pageSize
        findPostInPage(firstReverse, pid)?.let { post ->
            val estimated = if (post.isFirst) 1 else forwardPages
            return resolveNovelForwardAuthorPage(tid, title, authorId, pid, forwardPages, estimated, onProgress)
        }

        var left = 2
        var right = pagination.totalPages
        var fetches = 0
        while (left <= right && fetches < AUTHOR_PAGE_SEARCH_LIMIT) {
            val reversePage = (left + right) / 2
            fetches++
            onProgress(i18n("搜尋作者頁 {} / {}", reversePage, pagination.totalPages))
            val page = when (val result = threadRepository.fetchThread(tid, authorId, page = reversePage, reverse = true)) {
                is YamiboResult.Success -> result.value
                else -> break
            }
            val range = page.pidRange()
            if (findPostInPage(page, pid) != null) {
                return resolveNovelForwardAuthorPage(
                    tid = tid,
                    title = title,
                    authorId = authorId,
                    pid = pid,
                    totalPages = forwardPages,
                    estimatedForwardPage = forwardPages - reversePage + 1,
                    onProgress = onProgress,
                )
            }
            if (range == null) break
            if (pid.value < range.first) {
                left = reversePage + 1
            } else {
                right = reversePage - 1
            }
        }

        return InAppLinkResolveResult.Failed(
            InAppLinkTarget.NovelDetailTarget(tid, title, authorId, i18n("無法精準定位，已開啟小說頁")),
            "author post search limit exceeded",
        )
    }

    private suspend fun resolveNovelForwardAuthorPage(
        tid: ThreadId,
        title: String,
        authorId: UserId,
        pid: PostId,
        totalPages: Int,
        estimatedForwardPage: Int,
        onProgress: (String) -> Unit,
    ): InAppLinkResolveResult {
        val startPage = estimatedForwardPage.coerceIn(1, totalPages.coerceAtLeast(1))
        val candidates = buildList {
            add(startPage)
            for (distance in 1..AUTHOR_FORWARD_VERIFY_RADIUS) {
                add(startPage - distance)
                add(startPage + distance)
            }
        }.filter { it in 1..totalPages }.distinct()

        candidates.forEach { page ->
            onProgress(i18n("確認作者頁 {} / {}", page, totalPages))
            val threadPage = when (val result = threadRepository.fetchThread(tid, authorId, page = page, reverse = false)) {
                is YamiboResult.Success -> result.value
                else -> return@forEach
            }
            if (findPostInPage(threadPage, pid) != null) {
                return InAppLinkResolveResult.Resolved(
                    InAppLinkTarget.ThreadReaderTarget(
                        tid = tid,
                        title = title,
                        threadType = ReadHistoryRepository.ThreadEntryType.Novel,
                        authorId = authorId,
                        initialPage = page,
                        targetPid = pid,
                    ),
                )
            }
        }

        return InAppLinkResolveResult.Failed(
            InAppLinkTarget.NovelDetailTarget(tid, title, authorId, i18n("無法精準定位，已開啟小說頁")),
            "author forward page verification failed",
        )
    }

    private suspend fun resolveNovelCommentPost(
        tid: ThreadId,
        title: String,
        authorId: UserId,
        targetPid: PostId,
        currentPage: Int,
        currentFullPage: ThreadPage,
        onProgress: (String) -> Unit,
    ): InAppLinkResolveResult {
        onProgress(i18n("尋找評論所屬正文"))
        findNearestPreviousAuthorPost(currentFullPage, authorId, targetPid)?.let { oPost ->
            return InAppLinkResolveResult.Resolved(
                InAppLinkTarget.CommentReaderTarget(tid, oPost.title.ifBlank { title }, oPost.pid, authorId, targetPid),
            )
        }

        var pageToScan = currentPage - 1
        var scanned = 0
        while (pageToScan >= 1 && scanned < COMMENT_BACK_SCAN_LIMIT) {
            scanned++
            onProgress(i18n("向前掃描評論頁 {}", pageToScan))
            val page = threadRepository.getCachedThread(tid, null, pageToScan)
                ?: when (val result = threadRepository.fetchThread(tid, authorId = null, page = pageToScan)) {
                    is YamiboResult.Success -> result.value
                    else -> break
                }
            page.posts.lastOrNull { it.author.uid == authorId }?.let { oPost ->
                return InAppLinkResolveResult.Resolved(
                    InAppLinkTarget.CommentReaderTarget(tid, oPost.title.ifBlank { title }, oPost.pid, authorId, targetPid),
                )
            }
            pageToScan--
        }

        return InAppLinkResolveResult.Failed(
            InAppLinkTarget.NovelDetailTarget(tid, title, authorId, i18n("無法精準定位，已開啟小說頁")),
            "nearest author post not found",
        )
    }

    private fun unsupported(url: String, reason: String): InAppLinkResolveResult {
        return InAppLinkResolveResult.Failed(InAppLinkTarget.UnsupportedTarget(url), reason)
    }

    private companion object {
        const val AUTHOR_PAGE_SEARCH_LIMIT = 6
        const val AUTHOR_FORWARD_VERIFY_RADIUS = 2
        const val COMMENT_BACK_SCAN_LIMIT = 2

        val forumPath = Regex("""/forum-(\d+)(?:-(\d+))?(?:-\d+)*\.html""")
        val spacePath = Regex("""/space-uid-(\d+)\.html""")
        val blogPath = Regex("""/blog-(\d+)-(\d+)\.html""")

        fun ThreadPage.pidRange(): IntRange? {
            val values = posts.filterNot { it.isPinned || it.isFirst }.map { it.pid.value }
            if (values.isEmpty()) return null
            return values.min()..values.max()
        }

        fun findPostInPage(page: ThreadPage, pid: PostId): Post? {
            return page.posts.firstOrNull { it.pid == pid }
        }

        fun findNearestPreviousAuthorPost(page: ThreadPage, authorId: UserId, targetPid: PostId): Post? {
            val targetIndex = page.posts.indexOfFirst { it.pid == targetPid }
            if (targetIndex <= 0) return null
            return page.posts.take(targetIndex).lastOrNull { it.author.uid == authorId }
        }
    }
}
