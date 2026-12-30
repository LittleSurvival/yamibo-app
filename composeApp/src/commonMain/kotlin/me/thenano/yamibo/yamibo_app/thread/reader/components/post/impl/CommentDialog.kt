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
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.payload.CaptchaAnswer
import io.github.littlesurvival.dto.payload.PostVerification
import io.github.littlesurvival.dto.payload.SecurityAnswer
import io.github.littlesurvival.dto.response.PostCommentFormResponse
import io.github.littlesurvival.dto.response.SeccodeImage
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
import me.thenano.yamibo.yamibo_app.repository.thread.readerText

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
    var onDemand by remember { mutableStateOf(false) }
    val needsImage = challenge?.requiresCaptcha == true || (onDemand && challenge?.onDemand == true)
    val needsAnswer = challenge?.requiresQuestion == true
    var answer by remember(retry) { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var image by remember(retry, refresh) { mutableStateOf<SeccodeImage?>(null) }
    var code by remember(retry, refresh) { mutableStateOf("") }
    var imageError by remember(retry, refresh) { mutableStateOf<String?>(null) }
    if (needsImage) {
        LaunchedEffect(challenge, retry, refresh) {
            when (val result = repository.fetchCommentCaptcha(challenge)) {
                is YamiboResult.Success -> image = result.value
                is YamiboResult.Failure -> imageError = i18n("驗證碼載入失敗")
                else -> imageError = i18n(errors.resolve(result))
            }
        }
    }
    val length = message.length - message.count { it.isLowSurrogate() }
    val canSubmit = current != null && message.isNotBlank() && (limit == null || length <= limit) &&
        (!needsImage || (image != null && imageError == null && code.isNotBlank())) &&
        (!needsAnswer || (challenge.questionHash.isNotBlank() && answer.isNotBlank()))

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
                if (needsAnswer) {
                    Text(remember(challenge) { challenge.question.readerText() })
                    OutlinedTextField(
                        value = answer,
                        onValueChange = { answer = it },
                        placeholder = { Text(i18n("請輸入答案")) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !submitting,
                        colors = yamiboMessageFieldColors(),
                    )
                }
                if (needsImage) {
                    image?.let { captcha ->
                        val context = LocalPlatformContext.current
                        AsyncImage(
                            model = remember(context, captcha) {
                                ImageRequest.Builder(context).data(captcha.bytes)
                                    .memoryCachePolicy(CachePolicy.DISABLED)
                                    .diskCachePolicy(CachePolicy.DISABLED)
                                    .build()
                            },
                            contentDescription = i18n("驗證碼"),
                            modifier = Modifier.fillMaxWidth().height(64.dp),
                            onError = { imageError = i18n("驗證碼載入失敗") },
                        )
                    }
                    imageError?.let { Text(it, color = colors.redAccent) }
                    YamiboActionChip(i18n("更換驗證碼"), { refresh++ }, enabled = !submitting && (image != null || imageError != null))
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        placeholder = { Text(i18n("驗證碼")) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !submitting && image != null && imageError == null,
                        colors = yamiboMessageFieldColors(),
                    )
                }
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
                    val verification = if (challenge == null || !needsImage && !needsAnswer) null else PostVerification(
                        captcha = if (needsImage) CaptchaAnswer(challenge.captchaHash, code) else null,
                        question = if (needsAnswer) SecurityAnswer(challenge.questionHash, answer) else null,
                    )
                    submitting = true
                    error = null
                    scope.launch {
                        try {
                            when (val result = repository.commentPost(current, message, verification)) {
                                is YamiboResult.Success -> {
                                    feedback.post(i18n("點評成功，刷新後更新評分/點評狀態"))
                                    onDismiss()
                                }
                                is YamiboResult.ApiFailure if challenge?.onDemand == true && result.code.contains("seccode") -> {
                                    onDemand = true
                                    refresh++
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
