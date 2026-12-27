package me.thenano.yamibo.yamibo_app.repository

import android.webkit.CookieManager
import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import kotlin.coroutines.resume
import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.YAMIBO_SITE
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import me.thenano.yamibo.yamibo_app.util.auth.completeAuthenticationCookies
import me.thenano.yamibo.yamibo_app.util.auth.loginDetectInterval
import me.thenano.yamibo.yamibo_app.util.auth.loginTimeout
import me.thenano.yamibo.yamibo_app.util.auth.parseCookieStringToMap
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

class AndroidAuthRepository(
    override val cookieStore: CookieStore,
    override val userStore: UserStore,
    override val yamiboClient: YamiboClient,
    private val forumFavoriteStore: ForumFavoriteStore? = null,
) : AuthRepository {
    override suspend fun fetchStatus(): YamiboResult<Boolean> {
        val session = cookieStore.load().orEmpty()
        if (completeAuthenticationCookies(session).isEmpty()) return YamiboResult.Failure(i18n("查無登入資料，請重新登入"))
        yamiboClient.setNativeCookies(session)
        return refreshSignedInProfile(session)
    }

    override suspend fun startLoginDetect(onSuccess: suspend () -> Unit, onTimeOut: () -> Unit) {
        var elapsed = Duration.ZERO

        while (elapsed < loginTimeout) {
            if (isLoggedIn()) {
                onSuccess()
                return
            }
            delay(loginDetectInterval)
            elapsed += loginDetectInterval
        }

        onTimeOut()
    }

    override fun restoreCookiesToWebView(onComplete: () -> Unit) {
        val cookieHeader = cookieStore.load()
        val cookies = parseCookieStringToMap(cookieHeader)
        if (cookies.isEmpty()) {
            onComplete()
            return
        }

        val persistentNames = completeAuthenticationCookies(cookieHeader).keys
        val manager = CookieManager.getInstance()
        val url = YAMIBO_SITE
        var remaining = cookies.size
        cookies.forEach { (name, value) ->
            manager.setCookie(
                url,
                cookieDirective(name, value, persist = name in persistentNames),
            ) {
                remaining -= 1
                if (remaining == 0) {
                    manager.flush()
                    onComplete()
                }
            }
        }
    }

    override fun syncCookieFromWebView() {
        val manager = CookieManager.getInstance()
        val url = YAMIBO_SITE
        val cookie = manager.getCookie(url) ?: return
        cookieStore.save(cookie)
        yamiboClient.setNativeCookies(cookie, importNox = true)
        completeAuthenticationCookies(cookie).forEach { (name, value) ->
            manager.setCookie(url, cookieDirective(name, value, persist = true))
        }
        manager.flush()
    }

    override suspend fun logOut() {
        yamiboClient.clearCookies(clearNox = false)
        userStore.clear()
        cookieStore.clear()
        forumFavoriteStore?.clear()
        CookieManager.getInstance().clearAllExceptNox(YAMIBO_SITE)
    }

    private suspend fun CookieManager.clearAllExceptNox(url: String) {
        val nox = parseCookieStringToMap(getCookie(url))[NOX_COOKIE_NAME]
        suspendCancellableCoroutine { continuation ->
            removeAllCookies {
                if (nox == null) {
                    flush()
                    if (continuation.isActive) continuation.resume(Unit)
                } else {
                    setCookie(url, "$NOX_COOKIE_NAME=$nox; Path=/; Secure") {
                        flush()
                        if (continuation.isActive) continuation.resume(Unit)
                    }
                }
            }
        }
    }

    companion object {
        private const val NOX_COOKIE_NAME = "nox_jst_v1"

        internal fun cookieDirective(name: String, value: String, persist: Boolean): String =
            if (persist) {
                "$name=$value; Max-Age=${AuthRepository.PERSISTENT_COOKIE_MAX_AGE_SECONDS}; Path=/; Secure; HttpOnly"
            } else {
                "$name=$value; Path=/; Secure"
            }
    }
}
