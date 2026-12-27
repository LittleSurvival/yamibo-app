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
import io.github.littlesurvival.dto.payload.CreditScore
import io.github.littlesurvival.dto.response.RateFormResponse
import io.github.littlesurvival.dto.value.CreditId
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.thread.readerText
import me.thenano.yamibo.yamibo_app.repository.thread.selectableScores

@Composable
internal fun RateDialog(
    onLoad: suspend () -> YamiboResult<RateFormResponse>,
    onRate: (List<CreditScore>, String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = YamiboTheme.colors
    val errors = LocalForumErrorMessageResolver.current
    var form by remember { mutableStateOf<RateFormResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    val inputs = remember { mutableStateMapOf<CreditId, String>() }
    var reason by remember { mutableStateOf("") }
    var notify by remember { mutableStateOf(false) }
    LaunchedEffect(retry) {
        error = null
        when (val result = onLoad()) {
            is YamiboResult.Success -> {
                form = result.value
                notify = result.value.noticeAuthorDefault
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
    val canSubmit = scores.isNotEmpty() && scores.size == inputs.values.count { it.isNotBlank() }
    AlertDialog(
        onDismissRequest = onDismiss,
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
                                enabled = options.isNotEmpty(),
                            )
                        }
                        RateOptionTextField(
                            value = reason,
                            onValueChange = { reason = it },
                            label = { Text(i18n("評分理由"), fontSize = 12.sp) },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            pickerTitle = i18n("選擇評分理由"),
                            options = form?.defaultReasons.orEmpty(),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { notify = !notify }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(i18n("通知作者"), color = colors.textDark, fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Checkbox(
                                checked = notify,
                                onCheckedChange = { notify = it },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = colors.brownPrimary,
                                    uncheckedColor = colors.textDark.copy(alpha = 0.5f),
                                    checkmarkColor = colors.creamBackground,
                                ),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            YamiboPrimaryButton(
                text = i18n("提交"),
                busyText = i18n("提交中..."),
                enabled = canSubmit,
                busy = false,
                onClick = {
                    onRate(scores, reason, notify)
                    onDismiss()
                },
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(i18n("取消"), color = colors.brownPrimary) }
        },
        containerColor = colors.creamSurface,
        titleContentColor = colors.brownPrimary,
        textContentColor = colors.textDark,
    )
}
