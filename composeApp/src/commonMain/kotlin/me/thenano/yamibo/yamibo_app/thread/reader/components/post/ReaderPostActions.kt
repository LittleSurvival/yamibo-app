package me.thenano.yamibo.yamibo_app.thread.reader.components.post

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Attachment
import io.github.littlesurvival.dto.model.ContentState
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.payload.DeletePostPayload
import io.github.littlesurvival.dto.payload.PostPasswordPayload
import io.github.littlesurvival.dto.query.EditPostQuery
import io.github.littlesurvival.dto.query.PostPasswordQuery
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.value.PostId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalForumRepository
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.thread.isReadable
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderDialog
import me.thenano.yamibo.yamibo_app.thread.reader.components.withReaderForm

internal sealed interface ReaderPostAction {
    data object More : ReaderPostAction
    data object Unlock : ReaderPostAction
    data object Delete : ReaderPostAction
    data object Comments : ReaderPostAction
    data class Files(val initial: Attachment? = null) : ReaderPostAction
}

internal typealias PostActionHandler = (Post, ReaderPostAction) -> Unit
internal val LocalReaderPostAction = compositionLocalOf<PostActionHandler?> { null }

/** One dialog host for both continuous and paged readers, independent of recycled floor segments. */
@Composable
internal fun rememberReaderPostActions(
    page: ThreadPage?,
    onUnlocked: suspend (PostId) -> Unit,
    onDeleted: suspend (Post) -> Unit,
): PostActionHandler? {
    if (page == null) return null
    val scope = rememberCoroutineScope()
    val forum = LocalForumRepository.current
    val navigator = LocalNavigator.current
    var selected by remember(page.thread.tid, page.viewer.uid) { mutableStateOf<Pair<Post, ReaderPostAction>?>(null) }
    val dismiss = { selected = null }
    selected?.let { (post, action) ->
        val readable = post.isReadable()
        val unlocked = page.viewer.isLoggedIn && post.contentState == ContentState.PasswordLocked
        val deletable = page.viewer.isLoggedIn && post.permissions.canDelete == true
        fun open(query: ThreadQuery) {
            dismiss()
            navigator.navigate(IThreadReaderScreen(post.tid, page.thread.title, viewQuery = query))
        }
        when (action) {
            ReaderPostAction.More -> ReaderDialog(i18n("樓層操作"), dismiss) {
                Text(i18n("第 {} 樓", post.floor) + "  ·  PID ${post.pid.value}")
                if (unlocked) YamiboActionChip(i18n("解鎖"), { selected = post to ReaderPostAction.Unlock })
                if (readable && (post.commentCount > 0 || post.comments.isNotEmpty())) {
                    YamiboActionChip(i18n("查看全部點評"), { selected = post to ReaderPostAction.Comments })
                }
                if (readable && post.attachments.any { it.canDownload && it.aid.value > 0 }) {
                    YamiboActionChip(i18n("查看附件"), { selected = post to ReaderPostAction.Files() })
                }
                YamiboActionChip(i18n("只看此樓"), { open(ThreadQuery(post.tid, postId = post.pid)) })
                if (post.author.uid.value > 0 && post.author.anonymous != true) {
                    YamiboActionChip(i18n("只看此作者"), { open(ThreadQuery(post.tid, authorId = post.author.uid)) })
                }
                if (deletable) {
                    YamiboActionChip(
                        if (post.isFirst) i18n("刪除主題") else i18n("刪除回覆"),
                        { selected = post to ReaderPostAction.Delete },
                    )
                }
            }
            ReaderPostAction.Unlock -> if (unlocked) {
                PostMutationDialog(page, post, delete = false, onDismiss = dismiss) {
                    dismiss()
                    scope.launch { onUnlocked(post.pid) }
                }
            }
            ReaderPostAction.Delete -> if (deletable) {
                PostMutationDialog(page, post, delete = true, onDismiss = dismiss) {
                    dismiss()
                    forum.invalidateForum(page.thread.fid)
                    if (post.isFirst) navigator.pop() else scope.launch { onDeleted(post) }
                }
            }
            ReaderPostAction.Comments -> if (readable) ReaderCommentsDialog(post, dismiss)
            is ReaderPostAction.Files -> if (readable) ReaderAttachmentDialog(post, action.initial, dismiss) {
                dismiss()
                scope.launch { onUnlocked(post.pid) }
            }
        }
    }
    return remember(page.thread.tid) {
        { post, action -> if (post.tid == page.thread.tid) selected = post to action }
    }
}

@Composable
private fun PostMutationDialog(
    page: ThreadPage,
    post: Post,
    delete: Boolean,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
) {
    val threads = LocalThreadRepository.current
    val auth = LocalAuthRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var uncertain by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val label = when {
        !delete -> i18n("解鎖")
        post.isFirst -> i18n("刪除主題")
        else -> i18n("刪除回覆")
    }
    val submit = afterKeyboardDismiss {
        if (busy || uncertain || (!delete && password.isEmpty())) return@afterKeyboardDismiss
        busy = true
        error = null
        scope.launch {
            var sent = false
            val result = auth.withReaderForm(page.viewer.uid) { hash ->
                sent = true
                if (delete) {
                    threads.deletePost(EditPostQuery(page.thread.fid, post.tid, post.pid), DeletePostPayload(hash))
                } else {
                    threads.unlockPost(PostPasswordQuery(post.tid, post.pid), PostPasswordPayload(hash, password))
                }
            }
            when (result) {
                is YamiboResult.Success -> {
                    password = ""
                    feedback.post(if (delete) i18n("已刪除") else i18n("已解鎖"))
                    onSuccess()
                }
                else -> {
                    uncertain = delete && sent && result is YamiboResult.Failure
                    error = if (uncertain) i18n("無法確認操作結果，請先重新整理並確認目前狀態。") else i18n(errors.resolve(result))
                    busy = false
                }
            }
        }
    }
    ReaderDialog(
        title = label,
        onDismiss = onDismiss,
        busy = busy,
        error = error,
        confirm = {
            YamiboPrimaryButton(label, i18n("處理中"), !uncertain && (delete || password.isNotEmpty()), busy, submit)
        },
    ) {
        if (delete) {
            Text(if (post.isFirst) page.thread.title else i18n("第 {} 樓", post.floor))
            Text(
                if (post.isFirst) i18n("確定刪除整個主題及所有回覆嗎？此操作無法復原。")
                else i18n("確定刪除此回覆嗎？此操作無法復原。"),
                color = YamiboTheme.colors.redAccent,
            )
        } else {
            YamiboTextField(
                password, { password = it }, i18n("樓層密碼"),
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
            )
        }
    }
}
