package me.thenano.yamibo.yamibo_app.repository.rest

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.*
import io.github.littlesurvival.rest.forum.viewthread.ComicPagination
import io.github.littlesurvival.rest.forum.viewthread.comiccatalog.ComicCatalogResponse
import io.github.littlesurvival.rest.forum.viewthread.comiccatalog.ComicChapter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.thenano.yamibo.yamibo_app.core.cache.DiskCache
import me.thenano.yamibo.yamibo_app.model.*
import me.thenano.yamibo.yamibo_app.model.page.*
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.ServerNoticeRepository
import me.thenano.yamibo.yamibo_app.repository.forum.HomePageLoader
import me.thenano.yamibo.yamibo_app.repository.forum.collectComicCatalog
import me.thenano.yamibo.yamibo_app.repository.servernotice.ForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.repository.servernotice.ServerNotice
import me.thenano.yamibo.yamibo_app.repository.thread.readerImages
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import org.junit.Assert.*
import org.junit.Test

class RestAccessAndCatalogTest {
    private val board = ForumId(16)
    private val tid = ThreadId(11)
    private val seed = ThreadSummary(tid, "ABC 1", board, hasPoll = false, url = "thread-11-1-1.html", author = User(UserId(5), "A"))
    private fun catalog(page: Int): ComicCatalogResponse {
        val start = (page - 1) * 2 + 1
        val chapters = (start..minOf(start + 1, 3)).map { number ->
            ComicChapter(ThreadId(10 + number), "ABC $number", number, 0, number)
        }
        return ComicCatalogResponse(tid, board, "ABC", "board_scan", false, 0, chapters, ComicPagination(page, 2, 3, 2))
    }

    @Test fun catalogChecksNumbersAndSeedAndKeepsUploaderMetadata() = runBlocking {
        val calls = mutableListOf<Int>()
        val result = collectComicCatalog(board, tid, listOf(seed)) { page ->
            calls.add(page)
            YamiboResult.Success(catalog(page))
        } as YamiboResult.Success
        assertEquals(listOf(1, 2), calls)
        assertTrue(result.value.fromCatalog)
        assertNull(result.value.error)
        assertEquals(listOf(11, 12, 13), result.value.threads.map { it.tid.value })
        assertEquals(seed.author, result.value.threads.first().author)
        assertNull(result.value.threads.last().author)
        val truncated = collectComicCatalog(board, tid, listOf(seed)) { page ->
            YamiboResult.Success(catalog(page).copy(scanTruncated = page == 2))
        } as YamiboResult.Success
        assertNotNull(truncated.value.error)
    }

    @Test fun incompleteOrDeniedCatalogNeverBecomesVerified() = runBlocking {
        suspend fun invalid(transform: (ComicCatalogResponse) -> ComicCatalogResponse) {
            val result = collectComicCatalog(board, tid, listOf(seed)) { page -> YamiboResult.Success(transform(catalog(page))) }
            assertTrue(result is YamiboResult.Failure)
        }
        invalid { it.copy(fid = ForumId(5)) }
        invalid { it.copy(seedTid = ThreadId(4)) }
        invalid { it.copy(orderType = 1) }
        invalid { it.copy(chapters = emptyList()) }
        invalid { it.copy(pagination = it.pagination.copy(page = 1)) }
        invalid { it.copy(chapters = it.chapters.map { entry -> entry.copy(tid = tid) }) }
        invalid { it.copy(chapters = it.chapters.map { entry -> entry.copy(number = 1) }) }
        val denied = YamiboResult.ApiFailure(403, "comic_thread_private", "private")
        assertEquals(denied, collectComicCatalog(board, tid, listOf(seed)) { denied })
    }

    @Test fun oldPinnedAndThreadDataDecodeAndKeepOldImagePositions() {
        val pin = Json.decodeFromString<PinnedItem>(
            """{"type":"io.github.littlesurvival.dto.page.PinnedItem.Thread","tid":11,"title":"ABC","url":"thread-11-1-1.html"}""",
        ) as PinnedItem.Thread
        assertEquals(tid, pin.tid)
        val page = Json.decodeFromString<ThreadPage>(
            """{"thread":{"tid":11,"title":"ABC","forum":{"fid":16,"name":"board","url":"board"}},
              "posts":[{"pid":12,"floor":1,"title":"","author":{"uid":5,"name":"A"},
              "timeCreate":{"text":"2020-02-01","epoch":1},"contentHtml":"<img src='https://bbs.yamibo.com/a.png'>",
              "tags":{"value":[]},"poll":null}]}""",
        )
        assertNull(page.thread.authorId)
        val previous = page.readerImages(null).single()
        assertEquals(12, previous.postId.value)
        val later = page.copy(thread = page.thread.copy(authorId = UserId(9)))
        assertTrue(later.readerImages(null).isEmpty())
        assertEquals(previous, later.readerImages(UserId(5)).single())
    }

    @Test fun homeCacheCannotLeakAcrossAccountsOrBePoisonedByAnOldResponse() = runBlocking {
        val cookies = object : CookieStore {
            var header = ""
            override fun save(value: String) { header = value }
            override fun load() = header
            override fun clear() { header = "" }
        }
        val pages = mutableMapOf<String, HomePage>()
        val cache = object : DiskCache<HomePage> {
            override fun set(key: String, value: HomePage, writeIndex: (() -> Unit)?) { pages[key] = value }
            override fun get(key: String) = pages[key]
            override fun remove(key: String) { pages.remove(key) }
            override fun removeByPrefix(prefix: String) { pages.keys.removeAll { it.startsWith(prefix) } }
            override fun clear() { pages.clear() }
        }
        val page = HomePage(emptyList(), listOf(ForumCategory("boards", listOf(ForumSummary(board, "test", "/")))))
        val loader = HomePageLoader(cache, cookies)
        val owner = "${AuthRepository.AUTH_COOKIE_KEY}=A"
        cookies.save(owner)
        var publications = 0
        loader.fetch(owner, { YamiboResult.Success(page) }, { publications++ })
        assertEquals(page, loader.cached())
        cookies.clear()
        assertNull(loader.cached())
        val expired = loader.fetch(owner, { YamiboResult.Success(page) }, { publications++ })
        assertTrue(expired is YamiboResult.ApiFailure)
        assertNull(loader.cached())
        assertEquals(1, publications)
        assertEquals(1, pages.size)
    }

    @Test fun errorsKeepSpecificRejectionsAndTranslateTransportAndLogin() = runBlocking {
        val resolver = ForumErrorMessageResolver(object : ServerNoticeRepository {
            override val notice = MutableStateFlow<ServerNotice?>(null)
            override suspend fun refresh(): ServerNotice? = null
            override suspend fun active524Message() = "outage"
        })
        assertEquals("outage", resolver.resolve(YamiboResult.ApiFailure(524, "x", "x")))
        assertNotEquals("login_before_enter_home", resolver.resolve(YamiboResult.ApiFailure(401, "x", "login_before_enter_home")))
        assertNotEquals("REST request failed", resolver.resolve(YamiboResult.Failure("REST request failed")))
        assertEquals("private forum", resolver.resolve(YamiboResult.ApiFailure(403, "access_denied", "private forum")))
    }
}
