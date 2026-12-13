package me.thenano.yamibo.yamibo_app.util.auth

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.value.FormHash
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** WebView display preferences must not select the parser used by native requests. */
fun nativeYamiboCookieHeader(
    cookieHeader: String?,
    cookiePrefix: String = AuthRepository.AUTH_COOKIE_KEY.removeSuffix("auth"),
): String = parseCookieStringToMap(cookieHeader)
    .filterKeys { !it.equals("${cookiePrefix}mobile", ignoreCase = true) }
    .entries.joinToString("; ") { (name, value) -> "$name=$value" }

/** Keep the persisted WebView snapshot intact; normalize every native import. */
fun YamiboClient.setNativeCookies(cookieHeader: String?, importNox: Boolean = false) {
    setCookie(nativeYamiboCookieHeader(cookieHeader), importNox = importNox)
}

internal val loginDetectInterval = 1.seconds
internal val loginTimeout = 5.minutes

internal fun completeAuthenticationCookies(cookieHeader: String?): Map<String, String> {
    val cookies = parseCookieStringToMap(cookieHeader)
    val auth = cookies[AuthRepository.AUTH_COOKIE_KEY]?.takeIf { it.isNotBlank() } ?: return emptyMap()
    val salt = cookies[AuthRepository.SALT_KEY_COOKIE_KEY]?.takeIf { it.isNotBlank() } ?: return emptyMap()
    return mapOf(AuthRepository.AUTH_COOKIE_KEY to auth, AuthRepository.SALT_KEY_COOKIE_KEY to salt)
}

/** Refresh the saved profile before reading its formhash. Never fall back to the old value. */
suspend fun AuthRepository.refreshFormHash(): YamiboResult<FormHash> =
    fetchStatus().flatMapSuccess { loggedIn ->
        if (!loggedIn) {
            YamiboResult.NotLoggedIn
        } else {
            currentUser()?.formHash?.let { YamiboResult.Success(it) }
                ?: YamiboResult.Failure(i18n("無法取得搜尋校驗碼，請刷新個人資料後重試"))
        }
    }
