package me.thenano.yamibo.yamibo_app.network

import android.webkit.CookieManager
import io.github.littlesurvival.YamiboClient
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.YAMIBO_SITE
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.util.auth.composeYamiboClientCookieHeader
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

/** Owns the single Yamibo client for the lifetime of the Android app process. */
internal object AndroidYamiboClientProvider {
    private val client: YamiboClient by lazy { YamiboClient(timeoutMillis = 30_000L, apiBaseUrl = "http://10.0.2.2:18781/source/plugin/yami_restful_api/v1/") }

    fun get(cookieStore: CookieStore): YamiboClient {
        val cookieHeader = composeYamiboClientCookieHeader(
            authenticationCookieHeader = cookieStore.load(),
            platformCookieHeader = CookieManager.getInstance().getCookie(YAMIBO_SITE),
        )
        client.setNativeCookies(cookieHeader, importNox = true)
        return client
    }
}
