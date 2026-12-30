package me.thenano.yamibo.yamibo_app.thread.editor.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.query.EditPostQuery
import io.github.littlesurvival.dto.response.EditablePostResponse
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.editor.ForumEditorState

/** A refreshed edit form already carries the new source. Only check the separate endpoint after an uncertain write. */
@Composable
internal fun EditorReview(state: ForumEditorState) {
    val form = state.edit ?: return
    val colors = YamiboTheme.colors
    val repository = LocalThreadRepository.current
    val errors = LocalForumErrorMessageResolver.current
    var open by remember { mutableStateOf(false) }
    YamiboActionChip(i18n("核對最新原文"), { open = true })
    if (!open) return

    var retry by remember { mutableIntStateOf(0) }
    var source by remember { mutableStateOf<EditablePostResponse?>(null) }
    var error by remember(retry) { mutableStateOf<String?>(null) }
    val current = state.newerSource
    if (current == null) {
        LaunchedEffect(retry) {
            val query = EditPostQuery(form.thread.fid, form.thread.tid, form.post.pid)
            when (val result = repository.fetchLatestPostSource(query)) {
                is YamiboResult.Success -> source = result.value
                else -> error = i18n(errors.resolve(result))
            }
        }
    }

    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(i18n("核對最新原文")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(i18n("目前編輯內容"), color = colors.brownPrimary)
                SelectionContainer { Text(listOf(state.subject, state.message.text).joinToString("\n")) }
                Text(i18n("最新原文"), color = colors.brownPrimary)
                val message = current?.message ?: source?.message
                if (message != null) {
                    SelectionContainer { Text(listOf(current?.subject ?: source?.subject, message).joinToString("\n")) }
                } else if (error != null) {
                    Text(error.orEmpty(), color = colors.redAccent)
                    YamiboActionChip(i18n("重試"), { retry++ })
                } else {
                    Text(i18n("載入中..."))
                }
            }
        },
        confirmButton = { YamiboActionChip(i18n("關閉"), { open = false }) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.brownPrimary,
        textContentColor = colors.textDark,
    )
}
