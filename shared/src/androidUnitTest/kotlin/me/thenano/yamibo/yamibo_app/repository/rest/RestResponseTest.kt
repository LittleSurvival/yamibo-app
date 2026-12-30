package me.thenano.yamibo.yamibo_app.repository.rest

import com.sun.net.httpserver.HttpServer
import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.ServerNoticeRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.ForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.repository.servernotice.ServerNotice
import org.junit.Assert.*
import org.junit.Test
import java.net.InetSocketAddress

class RestResponseTest {
    private val resolver = ForumErrorMessageResolver(object : ServerNoticeRepository {
        override val notice = MutableStateFlow<ServerNotice?>(null)
        override suspend fun refresh(): ServerNotice? = null
        override suspend fun active524Message(): String? = null
    })

    private suspend fun load(status: Int, json: String): YamiboResult<*> {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/home.php") { request ->
            val payload = json.encodeToByteArray()
            request.responseHeaders.add("Content-Type", "application/json")
            request.sendResponseHeaders(status, payload.size.toLong())
            request.responseBody.use { it.write(payload) }
        }
        server.start()
        val api = YamiboClient(apiBaseUrl = "http://127.0.0.1:${server.address.port}/v1/", timeoutMillis = 5000)
        return try {
            api.home.space.pm.get(1)
        } finally {
            api.close()
            server.stop(0)
        }
    }

    @Test fun guestPmKeepsDiscuzDetailsWhilePresentingLogin() = runBlocking {
        val body = """{"success":false,"api_version":"1.0","error":{"code":"login_before_enter_home","message":"login_before_enter_home","details":{"discuz_message":"login_before_enter_home"}}}"""
        val rejection = load(401, body) as YamiboResult.ApiFailure
        assertEquals(401, rejection.statusCode)
        assertEquals("login_before_enter_home", rejection.code)
        assertEquals(rejection.code, rejection.reason)
        assertEquals(rejection.code, rejection.details!!.jsonObject.getValue("discuz_message").jsonPrimitive.content)
        assertEquals(i18n("請先登入"), resolver.resolve(rejection))
        assertEquals(i18n("請先登入"), resolver.resolve(rejection.reason))
    }

    @Test fun privateForumAndMalformedPayloadStayDistinct() = runBlocking {
        val rejection = load(403, """{"success":false,"api_version":"1.0","error":{"code":"private","message":"private board"}}""")
        assertEquals("private board", resolver.resolve(rejection))
        val bad = load(200, """{"success":true,"api_version":"1.0","data":{}}""")
        assertTrue(bad is YamiboResult.Failure)
        assertEquals(i18n("伺服器回傳的資料格式有誤，請稍後重試。"), resolver.resolve(bad))
    }
}
