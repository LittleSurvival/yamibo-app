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
import me.thenano.yamibo.yamibo_app.LocalForumRepository
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.thread.editor.IForumEditorScreen
import me.thenano.yamibo.yamibo_app.webview.action.IActionWebView

@Composable
internal fun rememberPostReply(page: ThreadPage?, onReturn: suspend () -> Unit): ((Post?) -> Unit)? {
    if (page == null || !page.permissions.canReplyThread || !page.viewer.isLoggedIn) return null
    val auth = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    val refresh by rememberUpdatedState(onReturn)
    return remember(page, auth, navigator, feedback) {
        reply@{ post: Post? ->
            if (post != null && (post.tid != page.thread.tid || !post.permissions.canReply)) return@reply
            if (auth.userStore.currentUid() != page.viewer.uid.value) {
                feedback.post(i18n("登入帳號已變更，請重新整理"))
                return@reply
            }
            val quoted = post?.takeUnless { it.isFirst }
            navigator.navigate(
                IForumEditorScreen(page.thread.fid, page.thread.tid, quotePid = quoted?.pid, source = quoted) {
                    scope.launch { refresh() }
                }
            )
        }
    }
}

/** Moderators and older plugins may allow web editing without exposing the author's private form. */
@Composable
internal fun rememberPostEditor(page: ThreadPage?, onReturn: suspend (PostId) -> Unit): ((Post) -> Unit)? {
    if (page == null || !page.viewer.isLoggedIn) return null
    val thread = page.thread
    val forums = LocalForumRepository.current
    val uid = page.viewer.uid
    val auth = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    val refresh by rememberUpdatedState(onReturn)
    return remember(thread, uid, auth, navigator, feedback, forums) {
        edit@{ post: Post ->
            if (post.tid != thread.tid || post.permissions.canEdit != true) return@edit
            if (auth.userStore.currentUid() != uid.value) {
                feedback.post(i18n("登入帳號已變更，請重新整理"))
                return@edit
            }
            if (post.permissions.canGetEditForm == true) {
                navigator.navigate(
                    IForumEditorScreen(thread.fid, thread.tid, editPid = post.pid, source = post) {
                        scope.launch { refresh(post.pid) }
                    }
                )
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
                        if (auth.userStore.currentUid() == uid.value) {
                            forums.invalidateForum(thread.fid)
                            scope.launch { refresh(post.pid) }
                        }
                    },
                )
            )
        }
    }
}
