package me.thenano.yamibo.yamibo_app.thread.reader.components.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.payload.SetThreadTagsPayload
import io.github.littlesurvival.dto.query.ThreadTagsQuery
import io.github.littlesurvival.dto.response.ThreadTagsResponse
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
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderDialog
import me.thenano.yamibo.yamibo_app.thread.reader.components.withReaderForm

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThreadTagsDialog(page: ThreadPage, onDismiss: () -> Unit, onChanged: () -> Unit) {
    val threads = LocalThreadRepository.current
    val forums = LocalForumRepository.current
    val auth = LocalAuthRepository.current
    val feedback = LocalAppFeedbackController.current
    val errors = LocalForumErrorMessageResolver.current
    val query = remember(page.thread.tid) { ThreadTagsQuery(page.thread.tid) }
    val scope = rememberCoroutineScope()
    var form by remember { mutableStateOf<ThreadTagsResponse?>(null) }
    var tags by remember { mutableStateOf(emptyList<String>()) }
    var draft by remember { mutableStateOf("") }
    var loading by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val canManage = form?.canManage == true
    val changed = tags != form?.currentTags?.map { it.name }

    LaunchedEffect(query, loading) {
        error = null
        when (val result = threads.fetchThreadTags(query)) {
            is YamiboResult.Success -> {
                form = result.value
                tags = result.value.currentTags.map { it.name }
            }
            else -> error = i18n(errors.resolve(result))
        }
    }

    fun update(selection: List<String>) {
        tags = selection
        error = null
        confirmClear = false
    }

    val submit = afterKeyboardDismiss {
        if (busy || !canManage || !changed || draft.isNotBlank()) return@afterKeyboardDismiss
        if (tags.isEmpty() && !confirmClear) {
            confirmClear = true
            return@afterKeyboardDismiss
        }
        busy = true
        error = null
        scope.launch {
            var sent = false
            val result = auth.withReaderForm(page.viewer.uid) { hash ->
                val payload = try {
                    SetThreadTagsPayload(hash, tags)
                } catch (_: IllegalArgumentException) {
                    return@withReaderForm YamiboResult.Failure(i18n("標籤格式不正確，請檢查名稱與長度。"))
                }
                sent = true
                threads.replaceThreadTags(query, payload)
            }
            when {
                result is YamiboResult.Success -> {
                    val saved = result.value.tags
                    forums.invalidateForum(page.thread.fid)
                    feedback.post(if (saved.isEmpty()) i18n("已清空標籤") else i18n("已儲存標籤「{}」", saved.joinToString("、")))
                    onChanged()
                }
                result is YamiboResult.Failure && sent -> {
                    form = null
                    confirmClear = false
                    error = i18n("無法確認操作結果，請先重新整理並確認目前狀態。")
                }
                else -> error = i18n(errors.resolve(result))
            }
            busy = false
        }
    }
    ReaderDialog(
        title = i18n("主題標籤"),
        onDismiss = onDismiss,
        busy = busy,
        error = error,
        confirm = {
            if (canManage) YamiboPrimaryButton(
                when {
                    confirmClear -> i18n("確認清空")
                    tags.isEmpty() -> i18n("清空標籤")
                    else -> i18n("儲存")
                },
                i18n("儲存中"), changed && draft.isBlank(), busy, submit,
            )
        },
    ) {
        when {
            form == null && error == null -> Text(i18n("載入中"))
            form == null -> YamiboActionChip(i18n("重新載入"), { loading++ })
            !canManage -> {
                if (tags.isNotEmpty()) Text(tags.joinToString("、"))
                Text(i18n("沒有管理此主題標籤的權限。"))
            }
            else -> {
                Text(i18n("目前標籤（{} / 5）", tags.size))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    tags.forEach { name ->
                        YamiboActionChip("$name ×", { update(tags - name) }, selected = true, enabled = !busy)
                    }
                    if (tags.isNotEmpty()) YamiboActionChip(i18n("全部移除"), { update(emptyList()) }, enabled = !busy)
                }
                if (confirmClear) {
                    Text(i18n("確定移除此主題的所有標籤嗎？"), color = YamiboTheme.colors.redAccent)
                }
                val name = draft.trim()
                val valid = name.length >= 2 && name.encodeToByteArray().size <= 20 &&
                    name.all { it.isLetterOrDigit() || it in " _-" } && name !in tags
                YamiboTextField(
                    draft, { draft = it; confirmClear = false }, i18n("新增標籤"), Modifier.fillMaxWidth(),
                    enabled = !busy && tags.size < 5, isError = draft.isNotEmpty() && !valid,
                )
                Text(i18n("至少兩個字元，最多 20 個 UTF-8 位元組。可用文字、數字、空格、底線與連字號。"))
                YamiboActionChip(i18n("加入"), { update(tags + name); draft = "" }, enabled = valid && !busy && tags.size < 5)
                val recent = form?.recentTags.orEmpty().map { it.name }.distinct().filterNot { it in tags }
                if (recent.isNotEmpty()) {
                    Text(i18n("最近使用"))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        recent.forEach { item ->
                            YamiboActionChip(item, { update(tags + item) }, enabled = !busy && tags.size < 5 && draft.isBlank())
                        }
                    }
                }
            }
        }
    }
}
