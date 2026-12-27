package me.thenano.yamibo.yamibo_app.network

import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

import io.github.littlesurvival.YamiboClient
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.YAMIBO_SITE
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.util.auth.composeYamiboClientCookieHeader
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSHTTPCookieStorage
import platform.Foundation.NSURL

/** Owns the single Yamibo client for the lifetime of the iOS app process. */
internal object IOSYamiboClientProvider {
    private val client: YamiboClient by lazy { YamiboClient(timeoutMillis = 60_000L) }

    suspend fun get(cookieStore: CookieStore): YamiboClient {
        val webViewCookieHeader = WKWebViewCookieBridge.cookieHeaderForUrl(YAMIBO_SITE)
        return hydrate(
            authenticationCookieHeader = cookieStore.load(),
            platformCookieHeader = listOfNotNull(foundationCookieHeader(), webViewCookieHeader)
                .filter { it.isNotBlank() }
                .joinToString("; "),
        )
    }

    suspend fun getForBackground(cookieStore: CookieStore): YamiboClient = get(cookieStore)

    private fun hydrate(
        authenticationCookieHeader: String?,
        platformCookieHeader: String?,
    ): YamiboClient {
        client.setNativeCookies(
            composeYamiboClientCookieHeader(authenticationCookieHeader, platformCookieHeader),
            importNox = true,
        )
        return client
    }

    private fun foundationCookieHeader(): String {
        val url = NSURL.URLWithString(YAMIBO_SITE) ?: return ""
        return NSHTTPCookieStorage.sharedHTTPCookieStorage.cookiesForURL(url)
            .orEmpty()
            .filterIsInstance<NSHTTPCookie>()
            .toCookieHeader()
    }

    private fun List<NSHTTPCookie>.toCookieHeader(): String =
        joinToString("; ") { cookie -> "${cookie.name}=${cookie.value}" }
}
