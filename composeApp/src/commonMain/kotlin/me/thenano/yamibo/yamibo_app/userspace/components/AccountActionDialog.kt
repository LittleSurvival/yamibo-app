package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.FormHash
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n

@Composable
internal fun AccountActionDialog(
    title: String,
    confirm: String,
    success: String,
    onDismiss: () -> Unit,
    onSuccess: () -> Unit,
    submit: suspend (FormHash) -> YamiboResult<*>,
    enabled: Boolean = true,
    formHash: FormHash? = null,
    content: @Composable ColumnScope.(busy: Boolean) -> Unit,
) {
    val colors = YamiboTheme.colors
    val auth = LocalAuthRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun act() {
        if (busy || !enabled) return
        val hash = formHash ?: auth.currentFormHash()
        if (hash == null || hash.value.isBlank()) {
            error = i18n("登入狀態已失效，請重新登入")
            return
        }
        busy = true
        error = null
        scope.launch {
            try {
                when (val result = submit(hash)) {
                    is YamiboResult.Success -> {
                        feedback.post(success)
                        onSuccess()
                    }
                    else -> error = i18n(errors.resolve(result))
                }
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textOnSurface,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                content(busy)
                error?.let { Text(it, color = colors.redAccent) }
            }
        },
        dismissButton = { YamiboActionChip(i18n("取消"), onDismiss, enabled = !busy) },
        confirmButton = {
            YamiboPrimaryButton(confirm, i18n("處理中..."), enabled, busy, afterKeyboardDismiss { act() })
        },
    )
}
