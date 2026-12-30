package me.thenano.yamibo.yamibo_app.repository

import android.webkit.CookieManager
import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.model.YamiboRoute
import me.thenano.yamibo.yamibo_app.model.page.ProfilePage
import me.thenano.yamibo.yamibo_app.repository.rest.isLoginRequired
import me.thenano.yamibo.yamibo_app.repository.rest.isMaintenance
import me.thenano.yamibo.yamibo_app.repository.rest.loadProfile
import me.thenano.yamibo.yamibo_app.repository.rest.loginRequired
import me.thenano.yamibo.yamibo_app.repository.servernotice.isForum524Failure
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import me.thenano.yamibo.yamibo_app.util.auth.completeAuthenticationCookies
import me.thenano.yamibo.yamibo_app.util.auth.loginDetectInterval
import me.thenano.yamibo.yamibo_app.util.auth.loginTimeout
import me.thenano.yamibo.yamibo_app.util.auth.parseCookieStringToMap
import kotlin.coroutines.resume
import kotlin.time.Duration

class AndroidAuthRepository(
    override val cookieStore: CookieStore,
    override val userStore: UserStore,
    override val yamiboClient: YamiboClient,
    private val forumFavoriteStore: ForumFavoriteStore? = null,
) : AuthRepository {
    override suspend fun isLoggedIn(): Boolean {
        return completeAuthenticationCookies(cookieStore.load()).isNotEmpty()
    }

    override suspend fun fetchStatus(): YamiboResult<Boolean> {
        if (!isLoggedIn()) return YamiboResult.Failure(i18n("查無登入資料，請重新登入"))

        val session = cookieStore.load().orEmpty()
        yamiboClient.setCookie(session)
        val profileResult = yamiboClient.loadProfile()
        if (readerAccessScope(session) != readerAccessScope(cookieStore.load().orEmpty())) return loginRequired()
        when (profileResult) {
            is YamiboResult.Success -> {
                userStore.save(profileResult.value)
                return YamiboResult.Success(true)
            }

            is YamiboResult.ApiFailure -> {
                if (profileResult.isLoginRequired) {
                    logOut()
                    return YamiboResult.Failure(i18n("登入資訊過期，請重新登入"))
                }
                if (profileResult.isMaintenance) return YamiboResult.Failure(i18n("伺服器正在維護中"))
                return profileResult
            }

            is YamiboResult.Failure -> {
                if (isForum524Failure(profileResult.reason)) return profileResult
                return YamiboResult.Failure(i18n("獲取用戶資料失敗: {}", profileResult.reason))
            }

            is YamiboResult.WafChallenge -> return profileResult
        }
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
        val url = YamiboRoute.Domain.build()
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
        val url = YamiboRoute.Domain.build()
        val cookie = manager.getCookie(url) ?: return
        cookieStore.save(cookie)
        yamiboClient.setCookie(cookie, importNox = true)
        completeAuthenticationCookies(cookie).forEach { (name, value) ->
            manager.setCookie(url, cookieDirective(name, value, persist = true))
        }
        manager.flush()
    }

    override fun currentUser(): ProfilePage? {
        return userStore.load()
    }

    override suspend fun logOut() {
        yamiboClient.clearCookies(clearNox = false)
        cookieStore.clear()
        userStore.clear()
        forumFavoriteStore?.clear()
        CookieManager.getInstance().clearAllExceptNox(YamiboRoute.Domain.build())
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
