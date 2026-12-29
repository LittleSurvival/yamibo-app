package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.YAMIBO_SITE
import me.thenano.yamibo.yamibo_app.network.WKWebViewCookieBridge
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import me.thenano.yamibo.yamibo_app.util.auth.completeAuthenticationCookies
import me.thenano.yamibo.yamibo_app.util.auth.loginDetectInterval
import me.thenano.yamibo.yamibo_app.util.auth.loginTimeout
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies
import platform.Foundation.NSDate
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieDomain
import platform.Foundation.NSHTTPCookieExpires
import platform.Foundation.NSHTTPCookieName
import platform.Foundation.NSHTTPCookiePath
import platform.Foundation.NSHTTPCookieSecure
import platform.Foundation.NSHTTPCookieStorage
import platform.Foundation.NSHTTPCookieValue
import platform.Foundation.NSURL
import platform.WebKit.WKWebsiteDataStore
import kotlin.time.Duration.Companion.seconds

class IOSAuthRepository(
    override val cookieStore: CookieStore,
    override val userStore: UserStore,
    override val yamiboClient: YamiboClient,
    private val forumFavoriteStore: ForumFavoriteStore? = null,
) : AuthRepository {
    override suspend fun fetchStatus(): YamiboResult<Boolean> {
        val session = cookieStore.load().orEmpty()
        if (completeAuthenticationCookies(session).isEmpty()) return YamiboResult.Failure(i18n("查無登入資料，請重新登入"))
        yamiboClient.setNativeCookies(session)
        // Keep WebView login completion bounded through network and WAF retries.
        return withTimeoutOrNull(20.seconds) { refreshSignedInProfile(session) }
            ?: YamiboResult.Failure(i18n("獲取用戶資料逾時，請稍後重試"))
    }

    override suspend fun startLoginDetect(onSuccess: suspend () -> Unit, onTimeOut: () -> Unit) {
        val detected = withTimeoutOrNull(loginTimeout) {
            while (true) {
                // Login may complete through XHR while subresources keep didFinish pending.
                WKWebViewCookieBridge.cookieHeaderForUrl(YAMIBO_SITE)?.let {
                    importCookieHeader(it)
                }
                if (isLoggedIn()) return@withTimeoutOrNull true
                delay(loginDetectInterval)
            }
        }
        if (detected == true) onSuccess() else onTimeOut()
    }

    override fun restoreCookiesToWebView(onComplete: () -> Unit) {
        val cookies = persistentAuthenticationCookies(cookieStore.load())
        if (cookies.isEmpty()) {
            onComplete()
            return
        }

        val storage = NSHTTPCookieStorage.sharedHTTPCookieStorage
        val webViewStore = WKWebsiteDataStore.defaultDataStore().httpCookieStore
        var remaining = cookies.size
        cookies.forEach { cookie ->
            storage.setCookie(cookie)
            webViewStore.setCookie(cookie) {
                remaining -= 1
                if (remaining == 0) onComplete()
            }
        }
    }

    override fun syncCookieFromWebView() {
        val url = NSURL.URLWithString(YAMIBO_SITE) ?: return
        val cookies = NSHTTPCookieStorage.sharedHTTPCookieStorage.cookiesForURL(url)
        if (!cookies.isNullOrEmpty()) {
            val cookieStrings = mutableListOf<String>()
            for (cookie in cookies) {
                if (cookie is NSHTTPCookie) {
                    cookieStrings.add("${cookie.name}=${cookie.value}")
                }
            }
            val cookieHeader = cookieStrings.joinToString("; ")
            importCookieHeader(cookieHeader)
        }
    }

    private fun importCookieHeader(cookieHeader: String) {
        val previousAuth = completeAuthenticationCookies(cookieStore.load())
        cookieStore.save(cookieHeader)
        yamiboClient.setNativeCookies(cookieHeader, importNox = true)
        if (completeAuthenticationCookies(cookieHeader) != previousAuth) {
            restoreCookiesToWebView()
        }
    }

    override suspend fun logOut() {
        yamiboClient.clearCookies(clearNox = false)
        userStore.clear()
        cookieStore.clear()
        forumFavoriteStore?.clear()

        WKWebViewCookieBridge.clearAll(preservingNames = setOf(NOX_COOKIE_NAME))
        val storage = NSHTTPCookieStorage.sharedHTTPCookieStorage
        val cookies = storage.cookies
        if (cookies != null) {
            for (cookie in cookies) {
                val httpCookie = cookie as NSHTTPCookie
                if (httpCookie.name != NOX_COOKIE_NAME) {
                    storage.deleteCookie(httpCookie)
                }
            }
        }
    }

    private companion object {
        const val NOX_COOKIE_NAME = "nox_jst_v1"
    }

    private fun persistentAuthenticationCookies(cookieHeader: String?): List<NSHTTPCookie> {
        val host = NSURL.URLWithString(YAMIBO_SITE)?.host ?: return emptyList()
        val expires = NSDate(
            timeIntervalSinceReferenceDate = NSDate().timeIntervalSinceReferenceDate +
                AuthRepository.PERSISTENT_COOKIE_MAX_AGE_SECONDS.toDouble(),
        )
        return completeAuthenticationCookies(cookieHeader).mapNotNull { (name, value) ->
            NSHTTPCookie.cookieWithProperties(
                mapOf(
                    NSHTTPCookieName to name,
                    NSHTTPCookieValue to value,
                    NSHTTPCookieDomain to host,
                    NSHTTPCookiePath to "/",
                    NSHTTPCookieSecure to "TRUE",
                    NSHTTPCookieExpires to expires,
                    "HttpOnly" to "TRUE",
                ),
            )
        }
    }
}
