package me.thenano.yamibo.yamibo_app.repository.rest

import com.sun.net.httpserver.HttpServer
import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.*
import io.github.littlesurvival.rest.forum.misc.*
import io.github.littlesurvival.rest.model.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import me.thenano.yamibo.yamibo_app.model.page.FavoriteType
import me.thenano.yamibo.yamibo_app.model.page.OrderType
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class RestMigrationTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private fun bytes(name: String) = requireNotNull(javaClass.getResourceAsStream("/v1test/$name.json")).use { it.readBytes() }
    private inline fun <reified T> fixture(name: String): T =
        json.decodeFromJsonElement(json.parseToJsonElement(bytes(name).decodeToString()).jsonObject.getValue("data"))

    private fun <T> YamiboResult<T>.ok(): T {
        check(this is YamiboResult.Success) { "Expected success but got $this" }
        return value
    }

    @Test fun homeBannersFixOnlyDiscuzBlocksAndLocalTargets() {
        val banner = SwiperItem(ThreadId(0), "", "https://bbs.yamibo.com/block/a/b.jpg", "thread-580200-1-1.html", true, "fixed")
        assertEquals("https://bbs.yamibo.com/data/attachment/block/a/b.jpg", banner.toBanner()!!.imageUrl)
        assertEquals(580200, banner.toBanner()!!.tId?.value)
        assertEquals(3, banner.copy(linkUrl = "/forum.php?mod=viewthread&amp;tid=3").toBanner()!!.tId?.value)
        assertEquals(4, banner.copy(tid = ThreadId(4)).toBanner()!!.tId?.value)
        val third = banner.copy(imageUrl = "//example.org/block/a.jpg", linkUrl = "https://example.org/thread-6-1-1.html").toBanner()!!
        assertEquals("https://example.org/block/a.jpg", third.imageUrl)
        assertNull(third.tId)
        assertNull(banner.copy(hasLink = false).toBanner()!!.tId)
        assertNull(banner.copy(imageUrl = "").toBanner())
    }

    @Test fun paginationHonorsServerCapsAndUnknownTotals() {
        val first = RestPagination(1, 20, null, hasMore = true).toPageNav()
        assertEquals(2, first.nextPageIndex)
        assertNull(first.totalPages)
        val capped = RestPagination(4, 20, 50, hasMore = false).toPageNav()
        assertNull(capped.nextPageIndex)
        assertEquals(3, capped.prevPageIndex)
        assertEquals(3, RestPagination(2, 20, null, 41).toPageNav().totalPages)
        assertEquals(1, RestPagination(1, 20, 0, 0).toPageNav().totalPages)
    }

    @Test fun scopedReadRetainsOrderingAndDoesNotExposeHiddenActions() {
        val data = fixture<ViewThreadResponse>("viewthread-read-html")
        val result = data.readerPage(ThreadId(184), UserId(1), false, false).ok()
        assertEquals(listOf(3349, 3351, 3352), result.posts.map { it.pid.value })
        assertEquals(2, result.pageNav?.nextPageIndex)
        assertTrue(result.posts.last().images.isEmpty())
        assertFalse(result.posts.last().canComment)
        assertTrue(result.posts.last().attachments.isEmpty())
        assertTrue(data.readerPage(ThreadId(184), null, false, false) is YamiboResult.Failure)
        assertTrue(data.readerPage(ThreadId(183), UserId(1), false, false) is YamiboResult.Failure)
        assertTrue(data.readerPage(ThreadId(184), UserId(1), true, false) is YamiboResult.Failure)
    }

    @Test fun inlineImagesPreferRestAndDoNotDuplicateOrLeakDeniedAttachments() {
        val data = fixture<ViewThreadResponse>("viewthread")
        val post = data.posts.single()
        val result = data.readerPage(ThreadId(3), null, false, false).ok().posts.single()
        assertTrue(result.images.single().url.contains("/yami_restful_api/v1/forum.php?mod=attachment"))
        assertFalse(result.contentHtml.contains("none.gif"))
        assertFalse(result.contentHtml.contains("aimg_tip"))
        val denied = post.copy(attachments = post.attachments.map { it.copy(canDownload = false) }).readerBody()
        assertTrue(denied.images.isEmpty())
        assertFalse(denied.html.contains("<img"))
        val twice = post.copy(message = post.message + post.message, imageIds = post.attachments.map { it.aid })
        assertEquals(2, twice.readerBody().images.size)
    }

    @Test fun ratingQuotasAndVotersPreserveCreditAndOptionIds() {
        val form = fixture<RateForm>("rate")
        assertEquals(listOf(1, -1), form.readerRateForm().ok().credits.single().availableScores)
        val exhausted = form.copy(credits = form.credits.map { it.copy(todayLeft = 0) })
        assertTrue(exhausted.readerRateForm().ok().credits.single().availableScores.isEmpty())
        assertEquals(1, fixture<RatingLogResponse>("ratings").readerRateResults().participantCount)
        val voters = fixture<VotersResponse>("voters").readerVoters()
        assertEquals(2, voters.pollOptions.size)
        assertEquals(1, voters.voters.size)
    }

    @Test fun profilesDoNotReuseAnotherUsersFormHashAndConversationsKeepTheirId() {
        val profile = fixture<ProfileResponse>("profile").toProfilePage()
        assertEquals(2, profile.uid.value)
        assertNull(profile.formHash)
        val inbox = fixture<PrivateMessageResponse>("pm-list").toMessageList()
        assertEquals(2, inbox.messages.size)
        assertEquals(1, inbox.unreadCount)
        val chat = fixture<PrivateMessageResponse>("pm").toConversation(UserId(1))
        assertEquals(6, chat.pmId?.value)
        assertEquals(1, chat.messages.size)
        assertEquals(5, fixture<NoticeResponse>("notice").toNoticePage().notices.size)
    }

    @Test fun accountScopesAndErrorKindsStayDistinct() {
        val name = AuthRepository.AUTH_COOKIE_KEY
        assertNotEquals(readerAccessScope("$name=userA"), readerAccessScope("$name=userB"))
        assertEquals(readerAccessScope("$name=userA"), readerAccessScope("$name=userA; nox_jst_v1=x"))
        assertFalse(YamiboResult.ApiFailure(403, "app_client_required", "x").isLoginRequired)
        assertTrue(loginRequired().isLoginRequired)
        assertTrue(YamiboResult.ApiFailure(503, "site_closed", "x").isMaintenance)
    }

    private fun withApi(vararg fixtures: String, block: suspend (YamiboClient, List<String>) -> Unit) = runBlocking {
        val requests = CopyOnWriteArrayList<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/") { exchange ->
            val index = requests.size
            requests.add("${exchange.requestMethod} ${exchange.requestURI} ${exchange.requestHeaders.getFirst("Yamibo-Platform")} ${exchange.requestHeaders.getFirst("Yamibo-Client")}")
            val payload = fixtures.getOrNull(index)?.let { bytes(it) } ?: byteArrayOf()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (payload.isEmpty()) 500 else 200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        val client = YamiboClient(apiBaseUrl = "http://127.0.0.1:${server.address.port}/v1/", timeoutMillis = 5000)
        try {
            block(client, requests)
            assertTrue(requests.toString(), requests.all { it.endsWith(" android app") })
            assertEquals(fixtures.size, requests.size)
        } finally {
            client.close()
            server.stop(0)
        }
    }

    @Test fun homeBoardAndSearchUseSdkRoutes() = withApi("forum-index", "app-session-member", "forum-display", "search") { api, requests ->
        val home = api.loadHome().ok()
        assertEquals(2, home.categories.single().forums.size)
        assertTrue(home.swiperImages.isEmpty())
        assertFalse(home.hasNewMessage)
        val board = api.loadBoard(ForumId(2), null, OrderType("latest", "orderby", "dateline"), 1).ok()
        assertEquals(6, board.threads.size)
        assertTrue(requests[2].contains("orderby=dateline"))
        val results = api.searchResults("REST", SearchId(3), 1).ok()
        assertEquals(6, results.threads.size)
        assertTrue(requests[3].contains("searchid=3"))
    }

    @Test fun profileAndNativeFavoritesCheckViewer() = withApi("profile", "app-session-member", "favorite", "favorite") { api, requests ->
        assertTrue(api.loadProfile() is YamiboResult.Failure)
        assertTrue(api.loadFavorites(UserId(1), FavoriteType.Thread, 1) is YamiboResult.ApiFailure)
        assertEquals(3, api.loadFavorites(UserId(2), FavoriteType.Thread, 1).ok().items.single().targetId)
        assertTrue(requests.last().contains("do=favorite"))
        assertFalse(requests.last().contains("appfavorites"))
    }
}
