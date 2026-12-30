package me.thenano.yamibo.yamibo_app.userspace.blog.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.page.BlogComment
import io.github.littlesurvival.dto.page.BlogPage
import io.github.littlesurvival.dto.response.BlogCommentFormResponse
import io.github.littlesurvival.dto.value.BlogId
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.favorite.WebsiteFavoriteButton
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.userspace.blog.IBlogEditorScreen
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash

@Composable
internal fun BlogActions(page: BlogPage, onUpdated: () -> Unit) {
    val navigator = LocalNavigator.current
    val auth = LocalAuthRepository.current
    val repository = LocalBlogRepository.current
    val userSpace = LocalUserSpaceRepository.current
    val feedback = LocalAppFeedbackController.current
    val blog = page.blog
    var deleting by remember { mutableStateOf(false) }
    FlowRow(
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (page.permissions.canFavorite && blog.author.uid.value > 0) {
            WebsiteFavoriteButton(FavoriteTarget.Blog(blog.blogId), blog.author.uid)
        }
        if (page.permissions.canEdit) {
            YamiboActionChip(i18n("編輯日誌"), {
                navigator.navigate(IBlogEditorScreen(blog.blogId, onSaved = onUpdated))
            })
        }
        if (page.permissions.canDelete == true) {
            YamiboActionChip(i18n("刪除日誌"), { deleting = true })
        }
    }
    if (deleting) {
        val action = rememberSpaceSubmission()
        val owner = remember { navigator.currentScreen }
        SpaceDialog(
            i18n("刪除日誌"), { deleting = false }, action, confirm = i18n("確認刪除"),
            onConfirm = {
                action.submit(request = {
                    auth.refreshFormHash().flatMapSuccess { repository.deleteBlog(blog.blogId, it) }
                }) {
                    deleting = false
                    userSpace.clearBlogPages()
                    feedback.post(i18n("已刪除日誌"))
                    if (navigator.currentScreen === owner) navigator.pop()
                }
            },
        ) {
            Text(i18n("將永久刪除「{}」及其留言，無法復原。", blog.title))
        }
    }
}

@Composable
internal fun BlogPasswordPrompt(blogId: BlogId, onUnlocked: () -> Unit) {
    val repository = LocalBlogRepository.current
    val auth = LocalAuthRepository.current
    val action = rememberSpaceSubmission()
    var password by remember { mutableStateOf("") }
    Column(
        Modifier.fillMaxWidth().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(i18n("此日誌需要密碼才能閱讀。"), color = YamiboTheme.colors.textOnBackground)
        SpaceInput(i18n("日誌密碼"), password, !action.busy, password = true) { password = it }
        action.error?.let { Text(it, color = YamiboTheme.colors.redAccent) }
        YamiboPrimaryButton(
            i18n("解鎖"), i18n("驗證中…"), password.isNotEmpty(), action.busy,
            onClick = afterKeyboardDismiss {
                action.submit(request = {
                    auth.refreshFormHash().flatMapSuccess { repository.unlockBlog(blogId, password, it) }
                }) {
                    password = ""
                    onUnlocked()
                }
            },
        )
    }
}

private enum class CommentAction { Reply, Edit, Delete }

@Composable
internal fun BlogCommentActions(
    page: BlogPage,
    comment: BlogComment,
    onUpdated: () -> Unit,
) {
    if (!page.viewer.isLoggedIn) return
    val repo = LocalBlogRepository.current
    var selected by remember { mutableStateOf<CommentAction?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (page.permissions.canComment && comment.canReply == true && comment.contentVisible != false) {
            YamiboActionChip(i18n("回覆"), { selected = CommentAction.Reply })
        }
        if (comment.canEdit == true) {
            YamiboActionChip(i18n("編輯"), { selected = CommentAction.Edit })
        }
        if (comment.canDelete) {
            YamiboActionChip(i18n("刪除"), { selected = CommentAction.Delete })
        }
    }
    val mode = selected ?: return
    val close = { selected = null }
    val blogId = page.blog.blogId
    if (mode == CommentAction.Edit) {
        SpaceDialogForm(i18n("取得留言原文"), close, { repo.fetchCommentForm(blogId, comment.commentId) }) { source ->
            CommentDialog(mode, page, comment, source, close, onUpdated)
        }
    } else {
        CommentDialog(mode, page, comment, null, close, onUpdated)
    }
}

@Composable
private fun CommentDialog(
    mode: CommentAction,
    page: BlogPage,
    comment: BlogComment,
    form: BlogCommentFormResponse?,
    close: () -> Unit,
    onUpdated: () -> Unit,
) {
    val repository = LocalBlogRepository.current
    val userSpace = LocalUserSpaceRepository.current
    val auth = LocalAuthRepository.current
    val feedback = LocalAppFeedbackController.current
    val action = rememberSpaceSubmission()
    val blogId = page.blog.blogId
    var message by remember { mutableStateOf(form?.comment?.message.orEmpty()) }
    val title = when (mode) {
        CommentAction.Edit -> i18n("編輯留言")
        CommentAction.Delete -> i18n("刪除留言")
        CommentAction.Reply -> i18n("回覆 {} 的留言", comment.author.name)
    }
    SpaceDialog(
        title, close, action, confirm = if (mode == CommentAction.Delete) i18n("確認刪除") else i18n("送出"),
        enabled = mode == CommentAction.Delete || message.isNotBlank() && message != form?.comment?.message,
        onConfirm = {
            action.submit(request = {
                when (mode) {
                    CommentAction.Edit -> repository.editComment(requireNotNull(form), message)
                    CommentAction.Reply -> auth.refreshFormHash().flatMapSuccess {
                        repository.postBlogComment(blogId, message, it, replyTo = comment.commentId)
                    }
                    CommentAction.Delete -> auth.refreshFormHash().flatMapSuccess {
                        repository.deleteComment(blogId, comment.commentId, it)
                    }
                }
            }) {
                userSpace.clearBlogPages()
                feedback.post(when {
                    it.moderated == true -> i18n("留言已送出，等待審核")
                    mode == CommentAction.Delete -> i18n("已刪除留言")
                    else -> i18n("留言已送出")
                })
                close()
                onUpdated()
            }
        },
    ) {
        if (mode == CommentAction.Delete) {
            Text(i18n("確認永久刪除 {} 的這則留言？", comment.author.name))
            if (comment.contentVisible != false) Text(comment.contentText.take(160))
        } else {
            SpaceInput(i18n("留言原文"), message, !action.busy, lines = 4) { message = it }
        }
    }
}
