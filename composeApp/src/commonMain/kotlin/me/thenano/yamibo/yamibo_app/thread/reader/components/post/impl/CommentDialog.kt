package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.response.PostCommentFormResponse
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.input.yamiboMessageFieldColors
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.editor.components.PostingVerification

@Composable
internal fun CommentDialog(post: Post, viewerId: UserId, onDismiss: () -> Unit) {
    val repository = LocalThreadRepository.current
    val auth = LocalAuthRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val feedback = LocalAppFeedbackController.current
    val colors = YamiboTheme.colors
    val scope = rememberCoroutineScope()
    var message by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var form by remember(retry) { mutableStateOf<PostCommentFormResponse?>(null) }
    var error by remember(retry) { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        when (val result = repository.fetchCommentForm(post.tid, post.pid)) {
            is YamiboResult.Success -> {
                val loaded = result.value
                when {
                    !loaded.viewer.isLoggedIn || loaded.viewer.uid != viewerId -> error = i18n("登入帳號已變更，請重新整理")
                    !loaded.canSubmit || loaded.formHash?.value.isNullOrBlank() -> error = i18n("目前無法點評")
                    else -> form = loaded
                }
            }
            else -> error = i18n(errors.resolve(result))
        }
    }

    val current = form
    val challenge = current?.captcha
    val limit = current?.commentLength?.takeIf { it > 0 }
    val verification = remember(challenge, retry) { PostingVerification(challenge) }
    val length = message.length - message.count { it.isLowSurrogate() }
    val canSubmit = current != null && message.isNotBlank() && (limit == null || length <= limit) && verification.ready

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text(i18n("點評")) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current == null && error == null) Text(i18n("正在載入選項"))
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 7,
                    enabled = !submitting,
                    colors = yamiboMessageFieldColors(),
                    placeholder = { Text(i18n("輸入內容...")) },
                )
                if (limit != null) Text(
                    "$length / $limit",
                    modifier = Modifier.align(Alignment.End),
                    color = if (length > limit) colors.redAccent else colors.textDark,
                )
                verification.Fields(enabled = !submitting)
                error?.let { Text(it, color = colors.redAccent) }
                if (error != null) {
                    val label = if (current == null) i18n("重試") else i18n("重新載入表單")
                    YamiboActionChip(label, { retry++ }, enabled = !submitting)
                }
            }
        },
        confirmButton = {
            YamiboPrimaryButton(
                text = i18n("送出點評"),
                busyText = i18n("提交中..."),
                enabled = canSubmit,
                busy = submitting,
                onClick = afterKeyboardDismiss {
                    if (submitting || !canSubmit) return@afterKeyboardDismiss
                    if (auth.userStore.currentUid() != viewerId.value) {
                        error = i18n("登入帳號已變更，請重新整理")
                        return@afterKeyboardDismiss
                    }
                    val answers = verification.verification()
                    submitting = true
                    error = null
                    scope.launch {
                        try {
                            when (val result = repository.commentPost(current, message, answers)) {
                                is YamiboResult.Success -> {
                                    feedback.post(i18n("點評成功，刷新後更新評分/點評狀態"))
                                    onDismiss()
                                }
                                is YamiboResult.ApiFailure if verification.requestImage(result) -> {
                                    error = i18n("請完成驗證後再發布")
                                }
                                else -> error = i18n("點評失敗: {}", i18n(errors.resolve(result)))
                            }
                        } finally {
                            submitting = false
                        }
                    }
                },
            )
        },
        dismissButton = { YamiboActionChip(i18n("取消"), onDismiss, enabled = !submitting) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.brownPrimary,
        textContentColor = colors.textDark,
    )
}
