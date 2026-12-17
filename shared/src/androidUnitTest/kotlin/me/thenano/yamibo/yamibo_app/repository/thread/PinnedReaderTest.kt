package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.core.ParseResult
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.PageNav
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.parse.ThreadPageParser
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadEntryType
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository

class PinnedReaderTest {
    private val owner = UserId(23)

    private fun post(id: Int, floor: String, pin: Boolean = false, author: Int = 23) =
        """
        <div class="plc" id="pid$id">
            <ul class="authi"><li class="mtit"><span class="y">${if(pin) "<img src='settop.png'>来自 " else ""}$floor#</span><span class="z"><a href="home.php?mod=space&amp;uid=$author">user</a></span></li></ul>
            <div class="message">post $id</div>
        </div>
    """

    private fun parse(body: String): ThreadPage = runBlocking {
        val html =
            """<link rel="canonical" href="https://bbs.yamibo.com/forum.php?mod=viewthread&amp;tid=58929">""" +
                body
        assertIs<ParseResult.Success<ThreadPage>>(ThreadPageParser().parse(html)).value
    }

    private val first = parse(post(1, "1") + post(6, "2") + post(9, "3"))
    private val full =
        parse(
            post(1, "1") +
                post(45, "", true) +
                post(8, "", true, 68) +
                post(53, "48", true) +
                post(6, "9", true) +
                post(9, "4")
        )

    @Test
    fun serverOrderWithNoFalseFloorsOrLeaks() {
        val result = first.withPinnedReplies(full, owner)
        assertEquals(listOf(1, 45, 53, 6, 9), result.posts.map { it.pid.value })
        assertEquals(listOf(1, 0, 0, 2, 3), result.posts.map { it.floor })
        assertEquals(listOf(false, true, true, true, false), result.posts.map { it.isPinned })
        assertTrue(result.isValidThreadPage(first.thread.tid, PostId(45), 1, owner))
        assertEquals(3, first.posts.size)
        assertFalse(first.posts.any { it.isPinned })
        assertEquals(result, result.withPinnedReplies(full, owner))
    }

    @Test
    fun offlineCopyHasPriority() {
        val offline = first.copy(posts = first.posts.map { it.copy(contentHtml = "local") })
        val result = offline.withPinnedReplies(full, owner)
        assertEquals("local", result.posts.single { it.pid.value == 6 }.contentHtml)
        assertEquals(1, result.posts.count { it.pid.value == 6 })
    }

    @Test
    fun stickyAndNumberedCopiesOnSamePageHaveOneCatalogKey() {
        val original =
            parse(post(1, "1") + post(44, "", true, 68) + post(2, "2") + post(44, "3", false, 68))
        val display = original.withPinnedReplies()
        assertEquals(listOf(1, 44, 2), display.posts.map { it.pid.value })
        assertEquals(3, display.posts[1].floor)
        assertTrue(display.posts[1].isPinned)
        assertEquals(4, original.posts.size)
        assertSame(display, display.withPinnedReplies())
    }

    @Test
    fun noPinsNoChange() {
        assertSame(first, first.withPinnedReplies(first, owner))
        assertSame(first, first.withPinnedReplies(full, UserId(99)))
    }

    @Test
    fun wrongRootOrPageOrThread() {
        val otherRoot = full.copy(posts = full.posts.drop(1))
        assertSame(first, first.withPinnedReplies(otherRoot, owner))
        assertSame(
            first,
            first.withPinnedReplies(
                full.copy(pageNav = PageNav(currentPage = 2, totalPages = 5)),
                owner,
            ),
        )
        assertSame(
            first,
            first.withPinnedReplies(
                full.copy(thread = full.thread.copy(tid = ThreadId(1000))),
                owner,
            ),
        )
        val second = first.copy(pageNav = PageNav(currentPage = 2, totalPages = 5))
        assertSame(second, second.withPinnedReplies(full, owner))
    }

    private fun stub(
        cached: ThreadPage?,
        onNetwork: () -> YamiboResult<ThreadPage>,
    ): ThreadRepository =
        Proxy.newProxyInstance(
            ThreadRepository::class.java.classLoader,
            arrayOf(ThreadRepository::class.java),
        ) { _, method, args ->
            when (method.name.substringBefore('-')) {
                "knownPageForPost" -> 4
                "getCachedThread" -> {
                    assertEquals(1, args[2])
                    if (args[1] == null) cached else first
                }
                "fetchThread" -> {
                    assertNull(args[1])
                    assertEquals(1, args[2])
                    assertEquals(false, args[3])
                    onNetwork()
                }
                else -> throw AssertionError(method.name)
            }
        } as ThreadRepository

    @Test
    fun cachedFirstPageResolvesTargetWithoutNetworkOrWrites() = runBlocking {
        val repo = stub(full) { throw AssertionError("unnecessary request") }
        val page = repo.readerPageWithPins(first, owner)
        assertEquals(3, page.posts.count { it.isPinned })
        val result = repo.fetchReaderStartPage(first.thread.tid, PostId(45), owner, 1)
        assertEquals(page, assertIs<YamiboResult.Success<ThreadPage>>(result).value)
    }

    @Test
    fun skipNetworkForUnrelatedPages() = runBlocking {
        val repo = stub(null) { throw AssertionError("unnecessary request") }
        val second = first.copy(pageNav = PageNav(currentPage = 2, totalPages = 4))
        assertSame(second, repo.readerPageWithPins(second, owner))
        assertSame(first, repo.readerPageWithPins(first, owner, cacheOnly = true))
        assertSame(full, repo.readerPageWithPins(full, null))
        assertSame(full, repo.readerPageWithPins(full, owner))
    }

    @Test
    fun refreshRespectsUpdatesAndUserAccess() = runBlocking {
        var count = 0
        val repo =
            stub(full) {
                count++
                YamiboResult.Success(first)
            }
        assertSame(first, repo.readerPageWithPins(first, owner, refresh = true))
        assertEquals(1, count)
        for (failure in
            listOf(
                YamiboResult.Failure("timeout"),
                YamiboResult.NoPermission("denied"),
                YamiboResult.NotLoggedIn,
            )) {
            val missing = stub(null) { failure }
            assertSame(first, missing.readerPageWithPins(first, owner))
        }
        assertSame(
            first,
            stub(full) { YamiboResult.NotLoggedIn }.readerPageWithPins(first, owner, refresh = true),
        )
        assertEquals(
            3,
            stub(full) { YamiboResult.Failure("timeout") }
                .readerPageWithPins(first, owner, refresh = true)
                .posts
                .count { it.isPinned },
        )
    }

    @Test
    fun cancelIsPropagated() = runBlocking {
        val repo = stub(null) { throw CancellationException("navigation") }
        assertFailsWith<CancellationException> { repo.readerPageWithPins(first, owner) }
        Unit
    }

    @Test
    fun commentsUseNumberedCopyButKeepPinOrder() {
        val front =
            parse(
                post(1, "1") + post(20, "", true) + post(44, "", true, 68) + post(2, "2", false, 68)
            )
        val later =
            parse(post(20, "20") + post(30, "30", false, 68) + post(44, "44", false, 68))
                .copy(pageNav = PageNav(currentPage = 2, totalPages = 2))
        val index = ChapterCommentIndex(front.thread.tid, owner)
        assertTrue(index.addPage(front))
        assertEquals(listOf(2), index.commentsFor(PostId(1)).map { it.pid.value })
        assertTrue(index.commentsFor(PostId(20)).isEmpty())
        assertTrue(index.addPage(later))
        val replies = index.commentsFor(PostId(20))
        assertEquals(listOf(44, 30), replies.map { it.pid.value })
        assertEquals(44, replies.first().floor)
        assertTrue(replies.first().isPinned)
        assertEquals(listOf(2), index.commentsFor(PostId(1)).map { it.pid.value })
    }

    @Test
    fun explicitLinkCanResolveAnUnnumberedStickyReply() {
        val front =
            parse(
                post(1, "1") +
                    post(20, "", true) +
                    post(44, "", true, 68)
                        .replace(
                            "post 44",
                            """<a href="forum.php?mod=redirect&amp;goto=findpost&amp;pid=20">ref</a>""",
                        )
            )
        val index = ChapterCommentIndex(front.thread.tid, owner)
        assertTrue(index.addPage(front))
        assertEquals(listOf(44), index.commentsFor(PostId(20)).map { it.pid.value })
        assertTrue(index.commentsFor(PostId(1)).isEmpty())
    }

    private inline fun <reified T> service(crossinline call: (String) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            call(method.name.substringBefore('-'))
        } as T

    private fun loader(
        threads: ThreadRepository,
        pid: Int,
        offline: Boolean,
        local: ThreadPage? = first,
    ): TextReaderPageLoader {
        val history =
            ReadHistoryRepository.ThreadReadingHistory(
                ThreadEntryType.Novel,
                "novel",
                first.thread.tid,
                null,
                null,
                null,
                null,
                owner,
                1,
                PostId(pid),
                "target",
                pid.toLong(),
                lastVisitTime = 123,
            )
        return TextReaderPageLoader(
            first.thread.tid,
            ThreadEntryType.Novel,
            owner,
            1,
            null,
            offline,
            null,
            false,
            null,
            null,
            null,
            ReadHistoryRepository.ThreadHistoryOrigin.Direct,
            service<ReadHistoryRepository> { name ->
                when (name) {
                    "getLatestTextPosition",
                    "getPosition" -> history
                    "getLatestImagePosition" -> null
                    else -> throw AssertionError(name)
                }
            },
            service<DownloadRepository> { name ->
                when (name) {
                    "getDownloadedPage" -> local
                    else -> throw AssertionError(name)
                }
            },
            threads,
        )
    }

    @Test
    fun restoresStickyPidAfterFullPageCacheExpires() = runBlocking {
        var count = 0
        val threads =
            stub(null) {
                count++
                YamiboResult.Success(full)
            }
        val (start, result) = loader(threads, 45, false).readOpeningPage(emptyMap(), emptyMap())
        assertEquals(PostId(45), start.history?.postId)
        val posts = assertIs<YamiboResult.Success<ThreadPage>>(result).value.posts
        assertEquals(listOf(1, 45, 53, 6, 9), posts.map { it.pid.value })
        assertEquals(1, count)
    }

    @Test
    fun localReadsAvoidBlockingRequestsAndOfflineModeStaysLocal() = runBlocking {
        val threads = stub(null) { throw AssertionError("network") }
        val result = loader(threads, 6, false).readOpeningPage(emptyMap(), emptyMap()).second
        assertEquals(first, assertIs<YamiboResult.Success<ThreadPage>>(result).value)
        val noReads = service<ThreadRepository> { throw AssertionError(it) }
        val local = loader(noReads, 45, true).readOpeningPage(emptyMap(), emptyMap()).second
        assertEquals(first, assertIs<YamiboResult.Success<ThreadPage>>(local).value)
        assertIs<YamiboResult.Failure>(
            loader(noReads, 45, true, null).readOpeningPage(emptyMap(), emptyMap()).second
        )
        Unit
    }

    @Test
    fun downloadedCopyStillSuppliesImagesWhenFollowingStickyFromTheFirstPage() = runBlocking {
        val archive = first.copy(posts = first.posts.map { it.copy(contentHtml = "local") })
        val downloads =
            service<DownloadRepository> { name ->
                when (name) {
                    "downloadedPageForPost" -> 7
                    "getDownloadedPage" -> archive
                    else -> throw AssertionError(name)
                }
            }
        val threads = stub(full) { throw AssertionError("network") }
        val result = threads.fetchReaderStartPage(first.thread.tid, PostId(45), owner, 1, downloads)
        val page = assertIs<YamiboResult.Success<ThreadPage>>(result).value
        assertTrue(page.posts[1].isPinned)
        assertEquals("local", page.posts.single { it.pid.value == 6 }.contentHtml)
    }
}
