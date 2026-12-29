package me.thenano.yamibo.yamibo_app.profile.sign

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.ktor.http.Url
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAppTaskManager
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalSignRepository
import me.thenano.yamibo.yamibo_app.event.AppEventBus
import me.thenano.yamibo.yamibo_app.event.events.SignStatusChangedEvent
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.task.AppTaskKey
import me.thenano.yamibo.yamibo_app.webview.PlatformWebViewScreen

internal class ISignWebView : Navigatable {
    override val id = buildId("sign-webview")

    @Composable
    override fun Content() {
        val auth = LocalAuthRepository.current
        val sign = LocalSignRepository.current
        val feedback = LocalAppFeedbackController.current
        val tasks = LocalAppTaskManager.current
        val owner = remember { auth.currentUser()?.user?.uid }
        val site = remember { Url(normalizeYamiboUrl("plugin.php?id=zqlj_sign")) }
        PlatformWebViewScreen(
            initialUrl = site.toString(),
            initialTitle = i18n("每日簽到"),
            useBackIcon = true,
            captureHtml = true,
            onHtmlAvailable = { url, html ->
                val page = runCatching { Url(url) }.getOrNull() ?: return@PlatformWebViewScreen
                if (owner == null || auth.currentUser()?.user?.uid != owner ||
                    page.protocol != site.protocol || page.host != site.host || page.port != site.port ||
                    page.encodedPath != site.encodedPath || page.parameters["id"] != "zqlj_sign" ||
                    isCloudflareChallengeHtml(html) || !isSignResultPageHtml(html)
                ) return@PlatformWebViewScreen
                tasks.launch(AppTaskKey("sign:manual-complete")) {
                    if (auth.currentUser()?.user?.uid != owner || sign.getKnownSignedToday() == true) return@launch
                    auth.syncCookieFromWebView()
                    sign.markTodaySigned()
                    AppEventBus.emit(SignStatusChangedEvent)
                    feedback.post(i18n("簽到成功"))
                }
            },
            onLoadError = { _, description ->
                feedback.post(i18n("簽到頁載入失敗：{}", description))
            },
        )
    }
}
