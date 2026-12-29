package me.thenano.yamibo.yamibo_app.repository.servernotice

import io.github.littlesurvival.core.YamiboResult
import io.ktor.http.Url
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.ServerNoticeRepository

internal val YamiboResult.ApiFailure.isLoginRequired: Boolean
    get() = statusCode == 401 || code == "login_required"

internal val YamiboResult.ApiFailure.isMaintenance: Boolean
    get() = statusCode == 503 || code == "maintenance" || code == "site_closed"

internal fun loginRequired() = YamiboResult.ApiFailure(401, "login_required", i18n("請先登入"))

internal fun invalidRequest() = YamiboResult.Failure(i18n("請求參數無效"))

/** Recognizes yamibo-api's HTTP envelope, never arbitrary response body text. */
fun isForum524Failure(message: String): Boolean {
    val match = HTTP_ENVELOPE.find(message) ?: return false
    if (match.groupValues[1] != "524") return false
    val url = runCatching { Url(match.groupValues[2]) }.getOrNull() ?: return false
    return url.protocol.name == "https" && url.host.equals("bbs.yamibo.com", ignoreCase = true) &&
        url.port == 443 && url.user == null && url.password == null
}

private val HTTP_ENVELOPE = Regex(
    """^\[HTTP (\d{3})][^\r\n]*\r?\n[ \t]*url[ \t]*:[ \t]*(\S+)[ \t]*\r?\n[ \t]*body[ \t]*:""",
)

class ForumErrorMessageResolver(private val notices: ServerNoticeRepository) {
    suspend fun resolve(result: YamiboResult<*>): String = when (result) {
        is YamiboResult.ApiFailure -> when {
            result.statusCode == 524 -> notices.active524Message() ?: result.reason
            result.isLoginRequired -> i18n("請先登入")
            result.isMaintenance -> i18n("伺服器正在維護中")
            result.code == "app_client_required" -> i18n("伺服器無法識別此版本，請更新 App 後重試。")
            result.statusCode == 403 && result.reason == result.code -> i18n("沒有權限存取此內容。")
            else -> resolve(result.reason)
        }
        is YamiboResult.Failure -> resolve(result.reason)
        else -> result.message()
    }

    suspend fun resolve(original: String): String =
        when {
            isForum524Failure(original) -> notices.active524Message() ?: original
            original == "REST request failed" -> i18n("暫時無法連線，請檢查網路設定後重試。")
            original == "login_before_enter_home" || original == "login_required" || original == "to_login" -> i18n("請先登入")
            original.startsWith("Unsupported REST API version") -> i18n("伺服器無法識別此版本，請更新 App 後重試。")
            original.startsWith("Invalid REST ") || original.startsWith("REST error response") ->
                i18n("伺服器回傳的資料格式有誤，請稍後重試。")
            else -> original
        }
}
