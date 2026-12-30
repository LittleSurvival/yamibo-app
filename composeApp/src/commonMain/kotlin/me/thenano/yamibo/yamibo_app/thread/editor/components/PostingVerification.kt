package me.thenano.yamibo.yamibo_app.thread.editor.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.PostCaptcha
import io.github.littlesurvival.dto.payload.CaptchaAnswer
import io.github.littlesurvival.dto.payload.PostVerification
import io.github.littlesurvival.dto.payload.SecurityAnswer
import io.github.littlesurvival.dto.response.SeccodeImage
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.input.yamiboMessageFieldColors
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.thread.readerText

/** One transient challenge per signed forum form. Refreshing invalidates the prior image and answer. */
internal class PostingVerification(private val challenge: PostCaptcha?) {
    private var onDemand by mutableStateOf(false)
    private var answer by mutableStateOf("")
    private var code by mutableStateOf("")
    private var image by mutableStateOf<SeccodeImage?>(null)
    private var imageError by mutableStateOf<String?>(null)
    private var generation by mutableIntStateOf(0)
    private val needsImage get() = challenge?.requiresCaptcha == true || onDemand
    private val needsAnswer get() = challenge?.requiresQuestion == true

    val ready get() = (!needsImage || (image != null && imageError == null && code.isNotBlank())) &&
        (!needsAnswer || (challenge?.questionHash?.isNotBlank() == true && answer.isNotBlank()))

    fun verification(): PostVerification? {
        if (challenge == null || !needsImage && !needsAnswer) return null
        return PostVerification(
            captcha = if (needsImage) CaptchaAnswer(challenge.captchaHash, code) else null,
            question = if (needsAnswer) SecurityAnswer(challenge.questionHash, answer) else null,
        )
    }

    fun requestImage(result: YamiboResult.ApiFailure): Boolean {
        if (!result.code.contains("seccode") || (challenge?.onDemand != true && !needsImage)) return false
        onDemand = true
        refresh()
        return true
    }

    private fun refresh() {
        image = null
        code = ""
        imageError = null
        generation++
    }

    @Composable
    fun Fields(enabled: Boolean) {
        val form = challenge ?: return
        if (needsAnswer) {
            Text(remember(form) { form.question.readerText() }, color = YamiboTheme.colors.textDark)
            OutlinedTextField(
                value = answer,
                onValueChange = { answer = it },
                placeholder = { Text(i18n("請輸入答案")) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                enabled = enabled,
                colors = yamiboMessageFieldColors(),
            )
        }
        if (!needsImage) return
        val repository = LocalThreadRepository.current
        val errors = LocalForumErrorMessageResolver.current
        LaunchedEffect(this, generation) {
            when (val result = repository.fetchCommentCaptcha(form)) {
                is YamiboResult.Success -> image = result.value
                is YamiboResult.Failure -> imageError = i18n("驗證碼載入失敗")
                else -> imageError = i18n(errors.resolve(result))
            }
        }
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
        imageError?.let { Text(it, color = YamiboTheme.colors.redAccent) }
        YamiboActionChip(i18n("更換驗證碼"), ::refresh, enabled = enabled && (image != null || imageError != null))
        OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            placeholder = { Text(i18n("驗證碼")) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            enabled = enabled && image != null && imageError == null,
            colors = yamiboMessageFieldColors(),
        )
    }
}
