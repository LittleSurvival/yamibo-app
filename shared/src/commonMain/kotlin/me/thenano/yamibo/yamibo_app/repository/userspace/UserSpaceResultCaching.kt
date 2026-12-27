package me.thenano.yamibo.yamibo_app.repository.userspace

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Viewer
import me.thenano.yamibo.yamibo_app.core.cache.DiskCache
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.auth.completeAuthenticationCookies
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

/** Profile visibility, blog access and messages all depend on who made the request. */
internal class UserSpaceSession(
    private val cookieStore: CookieStore,
    private val client: YamiboClient,
    val currentUid: () -> Int,
) {
    private fun prefix(uid: Int) = "viewer_${uid}_v2_"

    fun key(suffix: String = "") = prefix(currentUid()) + suffix

    suspend fun <T> request(block: suspend YamiboClient.() -> YamiboResult<T>): YamiboResult<T> {
        val revision = UserStore.accountRevision
        val uid = currentUid()
        val cookies = cookieStore.load().orEmpty()
        client.setNativeCookies(cookies)
        val result = try {
            client.block()
        } catch (_: IllegalArgumentException) {
            // SDK query and form constructors reject invalid page numbers, IDs and empty form data.
            return invalidRequest()
        }
        if (revision != UserStore.accountRevision || uid != currentUid() ||
            completeAuthenticationCookies(cookies) != completeAuthenticationCookies(cookieStore.load())
        ) {
            return YamiboResult.Failure(i18n("登入帳號已變更"))
        }
        return result
    }

    fun <T : Any> cache(
        viewer: Viewer,
        cache: DiskCache<T>,
        suffix: String,
        value: T,
        alias: String? = null,
    ): YamiboResult<T> {
        val uid = currentUid()
        if (!viewer.isLoggedIn && uid > 0) return loginRequired()
        if (viewer.uid.value != uid) return YamiboResult.Failure(i18n("登入帳號已變更"))
        val prefix = prefix(uid)
        cache.set(prefix + suffix, value)
        if (alias != null && alias != suffix) cache.set(prefix + alias, value)
        return YamiboResult.Success(value)
    }
}
