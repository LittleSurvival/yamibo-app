package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.page.ProfilePage
import io.github.littlesurvival.dto.value.FormHash
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.servernotice.isLoginRequired
import me.thenano.yamibo.yamibo_app.repository.servernotice.isMaintenance
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.auth.completeAuthenticationCookies

interface AuthRepository {
    val cookieStore: CookieStore
    val userStore: UserStore
    val yamiboClient: YamiboClient

    suspend fun isLoggedIn(): Boolean = completeAuthenticationCookies(cookieStore.load()).isNotEmpty()
    suspend fun fetchStatus(): YamiboResult<Boolean>

    suspend fun startLoginDetect(onSuccess: suspend () -> Unit, onTimeOut: () -> Unit = {})
    fun restoreCookiesToWebView(onComplete: () -> Unit = {})
    fun syncCookieFromWebView()

    fun currentUser(): ProfilePage? = userStore.load()
    fun currentFormHash(): FormHash? = userStore.currentFormHash()

    suspend fun logOut()

    companion object {
        const val AUTH_COOKIE_KEY = "EeqY_2132_auth"
        const val SALT_KEY_COOKIE_KEY = "EeqY_2132_saltkey"
        const val PERSISTENT_COOKIE_MAX_AGE_SECONDS = 400L * 24 * 60 * 60
    }
}

/** The profile describes the account. Only the matching active session supplies a form hash. */
internal suspend fun AuthRepository.refreshSignedInProfile(cookies: String): YamiboResult<Boolean> {
    val revision = UserStore.accountRevision
    val credentials = completeAuthenticationCookies(cookies)
    fun sessionChanged() = revision != UserStore.accountRevision ||
        credentials != completeAuthenticationCookies(cookieStore.load())

    val result = yamiboClient.home.spacecp.appsession.get().flatMapSuccess { session ->
        val uid = session.user?.uid?.takeIf { it.value > 0 } ?: return@flatMapSuccess loginRequired()
        val hash = session.formHash
        if (hash == null || hash.value.isBlank()) {
            return@flatMapSuccess YamiboResult.Failure(i18n("登入狀態已失效，請重新登入"))
        }
        yamiboClient.home.space.profile.get().flatMapSuccess { profile ->
            when {
                !profile.viewer.isLoggedIn -> loginRequired()
                sessionChanged() || uid != profile.user.uid || uid != profile.viewer.uid ->
                    YamiboResult.Failure(i18n("登入帳號已變更"))
                else -> {
                    userStore.save(profile, hash)
                    YamiboResult.Success(true)
                }
            }
        }
    }
    // A delayed rejection must never sign out an account that logged in while this request ran.
    if (result !is YamiboResult.Success && sessionChanged()) return loginRequired()
    if (result is YamiboResult.ApiFailure) {
        if (result.isLoginRequired) {
            logOut()
            return YamiboResult.Failure(i18n("登入資訊過期，請重新登入"))
        }
        if (result.isMaintenance) return YamiboResult.Failure(i18n("伺服器正在維護中"))
    }
    return result
}
