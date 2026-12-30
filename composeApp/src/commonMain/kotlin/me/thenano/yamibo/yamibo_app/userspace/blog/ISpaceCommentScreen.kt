package me.thenano.yamibo.yamibo_app.userspace.blog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.model.SpaceCommentTarget
import io.github.littlesurvival.dto.value.BlogCommentId
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpaceInput
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpacePage
import me.thenano.yamibo.yamibo_app.userspace.blog.components.rememberSpaceSubmission
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash

/** The space API can write to a known target but does not list wall or share comments. */
class ISpaceCommentScreen(
    private val target: SpaceCommentTarget,
    private val replyTo: BlogCommentId? = null,
) : Navigatable {
    override val id = buildId(target, replyTo?.value)

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.current
        val repository = LocalBlogRepository.current
        val auth = LocalAuthRepository.current
        val feedback = LocalAppFeedbackController.current
        val title = when (target) {
            is SpaceCommentTarget.Blog -> i18n("日誌留言")
            is SpaceCommentTarget.Photo -> i18n("照片留言")
            is SpaceCommentTarget.Wall -> i18n("留言板")
            is SpaceCommentTarget.Share -> i18n("分享留言")
        }
        SpacePage(title) {
            var message by remember { mutableStateOf("") }
            val action = rememberSpaceSubmission()
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(when (target) {
                    is SpaceCommentTarget.Blog -> i18n("日誌 #{}", target.id.value)
                    is SpaceCommentTarget.Photo -> i18n("照片 #{}", target.id.value)
                    is SpaceCommentTarget.Wall -> i18n("會員 #{} 的留言板", target.id.value)
                    is SpaceCommentTarget.Share -> i18n("分享 #{}", target.id.value)
                })
                if (replyTo != null) Text(i18n("回覆留言 #{}", replyTo.value))
                SpaceInput(i18n("留言內容"), message, !action.busy, lines = 5) { message = it }
                action.error?.let { Text(it, color = YamiboTheme.colors.redAccent) }
                YamiboPrimaryButton(
                    i18n("送出留言"), i18n("送出中…"), message.isNotBlank(), action.busy,
                    onClick = afterKeyboardDismiss {
                        action.submit(request = {
                            auth.refreshFormHash().flatMapSuccess {
                                repository.postSpaceComment(target, message, it, replyTo)
                            }
                        }) {
                            feedback.post(if (it.moderated == true) i18n("留言已送出，等待審核") else i18n("留言已送出"))
                            if (navigator.currentScreen === this@ISpaceCommentScreen) navigator.pop()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    fillContentWidth = true,
                )
            }
        }
    }
}
