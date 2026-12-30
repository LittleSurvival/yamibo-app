package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import me.thenano.yamibo.yamibo_app.model.page.ProfilePage
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

interface AuthRepository {
    val cookieStore: CookieStore
    val userStore: UserStore
    val yamiboClient: YamiboClient

    suspend fun isLoggedIn(): Boolean
    suspend fun fetchStatus(): YamiboResult<Boolean>

    suspend fun startLoginDetect(onSuccess: suspend () -> Unit, onTimeOut: () -> Unit = {})
    fun restoreCookiesToWebView(onComplete: () -> Unit = {})
    fun syncCookieFromWebView()

    fun currentUser(): ProfilePage?

    suspend fun logOut()

    companion object {
        const val AUTH_COOKIE_KEY = "EeqY_2132_auth"
        const val SALT_KEY_COOKIE_KEY = "EeqY_2132_saltkey"
        const val PERSISTENT_COOKIE_MAX_AGE_SECONDS = 400L * 24 * 60 * 60
    }
}
