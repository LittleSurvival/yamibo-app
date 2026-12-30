package me.thenano.yamibo.yamibo_app.thread.reader.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash

@Composable
internal fun ReaderDialog(
    title: String,
    onDismiss: () -> Unit,
    busy: Boolean = false,
    error: String? = null,
    confirm: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = YamiboTheme.colors
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textDark,
        textContentColor = colors.textDark,
        title = { Text(title) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                content()
                if (error != null) Text(error, color = colors.redAccent)
            }
        },
        dismissButton = { YamiboActionChip(i18n("關閉"), onDismiss, enabled = !busy) },
        confirmButton = confirm,
    )
}

/** Keep a write bound to the viewer who opened the dialog, including across form-hash refresh. */
internal suspend fun <T> AuthRepository.withReaderForm(
    viewer: UserId,
    action: suspend (FormHash) -> YamiboResult<T>,
): YamiboResult<T> {
    val revision = UserStore.accountRevision
    fun changed() = viewer.value <= 0 || userStore.currentUid() != viewer.value || UserStore.accountRevision != revision
    if (changed()) return YamiboResult.Failure("Login changed during request")
    return refreshFormHash().flatMapSuccess { hash ->
        if (changed()) YamiboResult.Failure("Login changed during request") else action(hash)
    }
}
