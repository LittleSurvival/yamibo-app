package me.thenano.yamibo.yamibo_app.network

import android.webkit.CookieManager
import io.github.littlesurvival.YamiboClient
import me.thenano.yamibo.yamibo_app.model.YamiboRoute
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.util.auth.composeYamiboClientCookieHeader

/** Owns the single Yamibo client for the lifetime of the Android app process. */
internal object AndroidYamiboClientProvider {
    private val client: YamiboClient by lazy { YamiboClient(timeoutMillis = 60_000L) }

    fun get(cookieStore: CookieStore): YamiboClient {
        val cookieHeader = composeYamiboClientCookieHeader(
            authenticationCookieHeader = cookieStore.load(),
            platformCookieHeader = CookieManager.getInstance().getCookie(YamiboRoute.Domain.build()),
        )
        client.setCookie(cookieHeader, importNox = true)
        return client
    }
}
