package me.thenano.yamibo.yamibo_app.thread.reader.components.post

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.PostId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.webview.action.IActionWebView

/** Discuz's edit form also carries anonymity, attachment and thread settings. */
@Composable
internal fun rememberPostEditor(page: ThreadPage?, onReturn: suspend (PostId) -> Unit): ((Post) -> Unit)? {
    if (page == null || !page.viewer.isLoggedIn) return null
    val thread = page.thread
    val uid = page.viewer.uid
    val auth = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    val refresh by rememberUpdatedState(onReturn)
    return remember(thread, uid, auth, navigator, feedback) {
        edit@{ post: Post ->
            if (post.tid != thread.tid || post.permissions.canEdit != true) return@edit
            if (auth.userStore.currentUid() != uid.value) {
                feedback.post(i18n("登入帳號已變更，請重新整理"))
                return@edit
            }
            val path = buildString {
                append("forum.php?mod=post&action=edit&fid=${thread.fid.value}&tid=${thread.tid.value}&pid=${post.pid.value}")
                if (post.isFirst && thread.sortId.value > 0) append("&sortid=${thread.sortId.value}")
                append("&mobile=2")
            }
            val topic = normalizeYamiboUrl("forum.php?mod=viewthread&tid=${thread.tid.value}")
            val prettyTopic = normalizeYamiboUrl("thread-${thread.tid.value}-")
            navigator.navigate(
                IActionWebView(
                    title = i18n("編輯帖子"),
                    initialUrl = normalizeYamiboUrl(path),
                    successCondition = { url ->
                        val target = url.substringBefore('#')
                        target == topic || target.startsWith("$topic&") || target.startsWith(prettyTopic)
                    },
                    onSuccess = {
                        if (auth.userStore.currentUid() == uid.value) scope.launch { refresh(post.pid) }
                    },
                )
            )
        }
    }
}
