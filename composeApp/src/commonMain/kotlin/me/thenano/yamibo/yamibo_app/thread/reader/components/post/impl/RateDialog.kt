package me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.payload.CreditScore
import io.github.littlesurvival.dto.response.RateFormResponse
import io.github.littlesurvival.dto.value.CreditId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.thread.readerText
import me.thenano.yamibo.yamibo_app.repository.thread.selectableScores

@Composable
internal fun RateDialog(post: Post, viewerId: UserId, onDismiss: () -> Unit) {
    val repository = LocalThreadRepository.current
    val auth = LocalAuthRepository.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    val colors = YamiboTheme.colors
    val errors = LocalForumErrorMessageResolver.current
    var form by remember { mutableStateOf<RateFormResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val inputs = remember { mutableStateMapOf<CreditId, String>() }
    var reason by remember { mutableStateOf("") }
    var notify by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        error = null
        when (val result = repository.fetchRatePopoutPage(post.tid, post.pid)) {
            is YamiboResult.Success -> {
                val loaded = result.value
                // Older plugins return canSubmit=false even for eligible members and omit all three hints.
                val legacy = loaded.formHash == null && loaded.reasonRequired == null && loaded.noticeAuthorRequired == null
                if (!loaded.viewer.isLoggedIn || loaded.viewer.uid != viewerId) {
                    error = i18n("登入帳號已變更，請重新整理")
                } else if (!loaded.canSubmit && !legacy) {
                    error = i18n("目前無法評分")
                } else {
                    form = loaded
                    notify = loaded.noticeAuthorRequired == true || loaded.noticeAuthorDefault
                }
            }
            else -> error = i18n(errors.resolve(result))
        }
    }

    val choices = form?.credits.orEmpty()
    val allowed = remember(choices) { choices.associate { it.id to it.selectableScores() } }
    val scores = choices.mapNotNull { credit ->
        val value = inputs[credit.id]?.toIntOrNull()?.takeIf { it in allowed.getValue(credit.id) }
        value?.let { CreditScore(credit.id, it) }
    }
    val notifyRequired = form?.noticeAuthorRequired == true
    val canSubmit = scores.isNotEmpty() && scores.size == inputs.values.count { it.isNotBlank() } &&
        (form?.reasonRequired != true || reason.isNotBlank())
    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        title = { Text(i18n("本帖評分"), fontWeight = FontWeight.Bold, fontSize = 20.sp) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                when {
                    error != null -> {
                        Text(error.orEmpty(), color = colors.redAccent)
                        TextButton(onClick = { retry++ }) { Text(i18n("重試"), color = colors.brownPrimary) }
                    }
                    form == null -> Text(i18n("正在載入選項"), color = colors.textDark)
                    else -> {
                        choices.forEach { credit ->
                            val value = inputs[credit.id].orEmpty()
                            val options = allowed.getValue(credit.id)
                            val title = remember(credit.title) { credit.title.readerText() }
                            Text(i18n("今日剩餘評分：{}", credit.todayLeft), fontSize = 12.sp)
                            RateOptionTextField(
                                value = value,
                                onValueChange = { inputs[credit.id] = it.trim() },
                                label = { Text(title.ifBlank { i18n("分數") }, fontSize = 12.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                pickerTitle = i18n("選擇分數"),
                                options = options.map { it.toString() },
                                compactGrid = true,
                                isError = value.isNotBlank() && scores.none { it.creditId == credit.id },
                                enabled = !submitting && options.isNotEmpty(),
                            )
                        }
                        RateOptionTextField(
                            value = reason,
                            onValueChange = { reason = it },
                            enabled = !submitting,
                            label = {
                                Text(if (form?.reasonRequired == true) i18n("評分理由（必填）") else i18n("評分理由"), fontSize = 12.sp)
                            },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            pickerTitle = i18n("選擇評分理由"),
                            options = form?.defaultReasons.orEmpty(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .clickable(enabled = !notifyRequired && !submitting) { notify = !notify }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(i18n("通知作者"), color = colors.textDark, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Checkbox(
                                checked = notify,
                                enabled = !notifyRequired && !submitting,
                                onCheckedChange = { notify = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colors.brownPrimary,
                                    uncheckedColor = colors.textDark.copy(alpha = 0.5f),
                                    checkmarkColor = colors.creamBackground,
                                    disabledCheckedColor = colors.brownPrimary.copy(alpha = 0.65f),
                                    disabledUncheckedColor = colors.textDark.copy(alpha = 0.4f),
                                ),
                            )
                        }
                        submitError?.let { Text(it, color = colors.redAccent) }
                    }
                }
            }
        },
        confirmButton = {
            YamiboPrimaryButton(
                text = i18n("送出評分"),
                busyText = i18n("提交中..."),
                enabled = canSubmit,
                busy = submitting,
                onClick = afterKeyboardDismiss {
                    if (submitting) return@afterKeyboardDismiss
                    val hash = form?.formHash ?: auth.currentFormHash()
                    if (auth.userStore.currentUid() != viewerId.value || hash == null) {
                        submitError = i18n("登入帳號已變更，請重新整理")
                        return@afterKeyboardDismiss
                    }
                    submitting = true
                    submitError = null
                    scope.launch {
                        try {
                            when (val result = repository.ratePost(post.tid, post.pid, scores, reason, hash, notify)) {
                                is YamiboResult.Success -> {
                                    feedback.post(i18n("評分成功，刷新後更新評分/點評狀態"))
                                    onDismiss()
                                }
                                else -> submitError = i18n("評分失敗: {}", i18n(errors.resolve(result)))
                            }
                        } finally {
                            submitting = false
                        }
                    }
                },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !submitting) {
                Text(i18n("取消"), color = colors.brownPrimary.copy(alpha = if (submitting) 0.4f else 1f))
            }
        },
        containerColor = colors.creamSurface,
        titleContentColor = colors.brownPrimary,
        textContentColor = colors.textDark,
    )
}
