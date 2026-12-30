package me.thenano.yamibo.yamibo_app.util.auth

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.value.FormHash
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** WebView display preferences must not select the parser used by native requests. */
fun nativeYamiboCookieHeader(
    cookieHeader: String?,
    cookiePrefix: String = AuthRepository.AUTH_COOKIE_KEY.removeSuffix("auth"),
): String = parseCookieStringToMap(cookieHeader)
    .filterKeys { !it.equals("${cookiePrefix}mobile", ignoreCase = true) }
    .entries.joinToString("; ") { (name, value) -> "$name=$value" }

private val cookieLock = SynchronizedObject()
// Both platforms own a single client. Remember only its last trusted guest clearance, never login cookies.
private var guestClient: YamiboClient? = null
private var guestClearance: String? = null

/** SDK 2.0.4 treats every empty auth import as logout, invalidating concurrent guest requests. */
fun YamiboClient.setNativeCookies(cookieHeader: String?, importNox: Boolean = false) {
    val header = nativeYamiboCookieHeader(cookieHeader)
    val noxOnly = ';' !in header && header.substringBefore('=').equals(NOX_COOKIE_NAME, ignoreCase = true)
    val guest = header.isEmpty() || noxOnly
    val clearance = header.takeIf { noxOnly && importNox }
    synchronized(cookieLock) {
        if (guest && guestClient === this && (clearance == null || clearance == guestClearance)) return
        setCookie(header, importNox = importNox)
        guestClient = if (guest) this else null
        guestClearance = clearance
    }
}

internal val loginDetectInterval = 1.seconds
internal val loginTimeout = 5.minutes

internal fun completeAuthenticationCookies(cookieHeader: String?): Map<String, String> {
    val cookies = parseCookieStringToMap(cookieHeader)
    val auth = cookies[AuthRepository.AUTH_COOKIE_KEY]?.takeIf { it.isNotBlank() } ?: return emptyMap()
    val salt = cookies[AuthRepository.SALT_KEY_COOKIE_KEY]?.takeIf { it.isNotBlank() } ?: return emptyMap()
    return mapOf(AuthRepository.AUTH_COOKIE_KEY to auth, AuthRepository.SALT_KEY_COOKIE_KEY to salt)
}

/** Get a fresh formhash for the active account without reloading the whole profile. */
suspend fun AuthRepository.refreshFormHash(): YamiboResult<FormHash> {
    val cookies = cookieStore.load()
    val expectedUser = currentUser()?.user?.uid
    yamiboClient.setNativeCookies(cookies)
    return yamiboClient.home.spacecp.appsession.get().flatMapSuccess { session ->
        val hash = session.formHash
        when {
            session.user == null || (expectedUser != null && session.user?.uid != expectedUser) -> loginRequired()
            readerAccessScope(cookieStore.load().orEmpty()) != readerAccessScope(cookies.orEmpty()) -> loginRequired()
            hash == null || hash.value.isBlank() -> YamiboResult.Failure(i18n("無法取得搜尋校驗碼，請刷新個人資料後重試"))
            else -> YamiboResult.Success(hash)
        }
    }
}
