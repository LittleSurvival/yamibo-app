package me.thenano.yamibo.yamibo_app.thread.editor.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.EditorAttachment
import io.github.littlesurvival.dto.payload.ForumAttachmentDeletePayload
import io.github.littlesurvival.dto.payload.ForumAttachmentUploadPayload
import io.github.littlesurvival.dto.query.ForumAttachmentDeleteQuery
import io.github.littlesurvival.dto.query.ForumAttachmentListQuery
import io.github.littlesurvival.dto.query.ForumAttachmentUploadQuery
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.input.rememberUploadPicker
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.thread.editor.ForumEditorState
import me.thenano.yamibo.yamibo_app.thread.editor.withoutFiles
import me.thenano.yamibo.yamibo_app.util.formatDownloadedByteSize

@Composable
internal fun EditorAttachmentsDialog(state: ForumEditorState, onDismiss: () -> Unit) {
    val threads = LocalThreadRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val scope = rememberCoroutineScope()
    val colors = YamiboTheme.colors
    val fid = requireNotNull(state.fid)
    val pid = state.target.editPid
    val files = state.files
    val limits = state.limits
    var images by remember { mutableStateOf(limits.imagesAllowed && !limits.filesAllowed) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember(images, retry) { mutableStateOf(true) }
    var error by remember(images, retry) { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<EditorAttachment?>(null) }
    var editing by remember { mutableStateOf<EditorAttachment?>(null) }
    var uncertain by remember { mutableStateOf(false) }
    val maxBytes = files.maxUploadBytes(limits)
    val remaining = files.availableUploads(limits)
    val canUpload = limits.allowed && limits.uploadSupported &&
        (if (images) limits.imagesAllowed else limits.filesAllowed)
    val enabled = !state.busy && !loading
    val canWrite = enabled && !uncertain
    val invalid = files.invalidSelections(limits, state.editor)

    fun uncertainResult() {
        uncertain = true
        error = i18n("請先重新整理附件清單，確認操作結果")
    }

    LaunchedEffect(images, retry) {
        when (val result = threads.fetchEditorAttachments(ForumAttachmentListQuery(fid, pid), images)) {
            is YamiboResult.Success -> {
                files.update(result.value, images, editing = pid != null)
                uncertain = false
            }
            else -> error = i18n(errors.resolve(result))
        }
        loading = false
    }

    val pick = rememberUploadPicker(imagesOnly = images, maxBytes = maxBytes) { file ->
        if (!canWrite || state.busy || state.target.account != UserStore.accountRevision) return@rememberUploadPicker
        val ext = file.filename.substringAfterLast('.', "").lowercase()
        val image = ext in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "avif", "heic")
        if (limits.extensions.isNotEmpty() && limits.extensions.none { it.trimStart('.').equals(ext, true) } ||
            image && !limits.imagesAllowed || !image && !limits.filesAllowed
        ) {
            error = i18n("此版面不支援這種附件格式")
            return@rememberUploadPicker
        }
        state.busy = true
        error = null
        scope.launch {
            try {
                val query = ForumAttachmentUploadQuery(fid, state.target.tid, pid)
                val payload = ForumAttachmentUploadPayload(state.hash, file)
                when (val result = threads.uploadForumAttachment(query, payload)) {
                    is YamiboResult.Success -> {
                        if (result.value.unused && result.value.aid.value > 0) {
                            files.add(result.value)
                            images = result.value.isImage
                        } else uncertainResult()
                    }
                    is YamiboResult.Failure -> uncertainResult()
                    is YamiboResult.ApiFailure if result.statusCode >= 500 -> uncertainResult()
                    else -> error = i18n(errors.resolve(result))
                }
            } finally {
                state.busy = false
            }
        }
    }

    fun remove(item: EditorAttachment) {
        val id = item.aid
        removing = null
        if (state.busy || state.target.account != UserStore.accountRevision) return
        if (id in files.used) {
            if (item.canDelete == true && id !in files.removed) files.removed.add(id)
            return
        }
        state.busy = true
        error = null
        scope.launch {
            try {
                val payload = ForumAttachmentDeletePayload(state.hash, listOf(id))
                when (val response = threads.deleteForumAttachments(ForumAttachmentDeleteQuery(fid), payload)) {
                    is YamiboResult.Success -> if (response.value.deleted == 1) {
                        files.forget(id)
                        val updated = state.message.text.withoutFiles(listOf(id))
                        if (updated != state.message.text) state.message = TextFieldValue(updated)
                    } else uncertainResult()
                    is YamiboResult.Failure -> uncertainResult()
                    is YamiboResult.ApiFailure if response.statusCode >= 500 -> uncertainResult()
                    else -> error = i18n(errors.resolve(response))
                }
            } finally {
                state.busy = false
            }
        }
    }

    val used = files.used.values.filter { it.isImage == images }
    val unused = files.unused.values.filter { it.isImage == images && it.aid !in files.used }.sortedByDescending { it.aid.value }
    val inline = remember(state.message.text) { files.inlineIds(state.message.text) }
    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        title = { Text(i18n("附件")) },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    EditorRow {
                        YamiboActionChip(i18n("檔案"), { images = false }, !images, !state.busy && !uncertain)
                        YamiboActionChip(i18n("圖片"), { images = true }, images, !state.busy && !uncertain)
                        YamiboActionChip(i18n("重新整理"), { retry++ }, enabled = enabled)
                    }
                }
                if (canUpload) item {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (maxBytes != null) Text(i18n("單檔上限 {}", formatDownloadedByteSize(maxBytes)), fontSize = 13.sp)
                        if (remaining != null) Text(i18n("還可上傳 {} 個檔案", remaining), fontSize = 13.sp)
                        if (limits.extensions.isNotEmpty()) Text(limits.extensions.joinToString("、"), fontSize = 12.sp)
                        YamiboActionChip(
                            i18n("選擇並上傳"), pick, selected = true,
                            enabled = canWrite && maxBytes != 0L && remaining != 0,
                        )
                        Text(i18n("取消發帖後，已上傳的檔案仍會保留在未使用附件中。"), fontSize = 12.sp)
                    }
                }
                if (invalid.isNotEmpty()) item {
                    Column {
                        Text(i18n("附件狀態已變更，請重新選擇附件"), color = colors.redAccent)
                        YamiboActionChip(i18n("取消失效的附件變更"), { files.dropSelections(invalid) }, enabled = enabled)
                    }
                }
                if (!enabled) item { Text(i18n("處理中...")) }
                error?.let { reason -> item { Text(reason, color = colors.redAccent) } }
                if (enabled && error == null && used.isEmpty() && unused.isEmpty()) item { Text(i18n("沒有附件")) }
                for ((bound, group) in listOf(true to used, false to unused)) {
                    if (group.isEmpty()) continue
                    item { Text(if (bound) i18n("帖子現有附件") else i18n("未使用附件"), color = colors.brownPrimary) }
                    items(group, key = { it.aid.value }) { item ->
                        val id = item.aid
                        val pending = id in files.removed
                        val allowed = bound || limits.allowed && if (item.isImage) limits.imagesAllowed else limits.filesAllowed
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
                            if (item.isImage) AttachmentPreview(id, if (bound) pid else null)
                            Text(item.filename)
                            Text(formatDownloadedByteSize(item.fileSize), fontSize = 12.sp)
                            EditorRow {
                                if (!pending && allowed) {
                                    if (!bound && id !in inline) {
                                        val picked = id in files.attached
                                        YamiboActionChip(i18n("附於文末"), {
                                            if (picked) files.attached.remove(id) else files.attached.add(id)
                                        }, picked, enabled)
                                    }
                                    if (state.canInsertCode) {
                                        YamiboActionChip(i18n("插入正文"), {
                                            val tag = if (item.isImage && state.editor.allowImageCode) "attachimg" else "attach"
                                            state.insert("[$tag]${id.value}[/$tag]")
                                            files.attached.remove(id)
                                            onDismiss()
                                        }, selected = id in inline, enabled = enabled)
                                    }
                                    if (bound || id in files.attached || id in inline) {
                                        YamiboActionChip(i18n("附件設定"), { editing = item }, id in files.metadata, enabled)
                                    }
                                }
                                if (pending) {
                                    YamiboActionChip(i18n("取消移除"), { files.removed.remove(id) }, enabled = enabled)
                                } else if (!bound || item.canDelete == true) {
                                    YamiboActionChip(
                                        if (bound) i18n("移除") else i18n("刪除"), { removing = item },
                                        enabled = canWrite && (!bound || files.removed.size < 100),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { YamiboActionChip(i18n("完成"), onDismiss, enabled = !state.busy) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.brownPrimary,
        textContentColor = colors.textDark,
    )
    editing?.let { AttachmentSettings(state, it) { editing = null } }
    removing?.let { target ->
        val bound = target.aid in files.used
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(target.filename) },
            text = {
                Text(if (bound) i18n("儲存帖子時將移除此附件及正文中的引用。")
                    else i18n("此附件會立即刪除，正文中的引用也會移除。"))
            },
            confirmButton = { YamiboActionChip(if (bound) i18n("移除") else i18n("刪除"), { remove(target) }) },
            dismissButton = { YamiboActionChip(i18n("取消"), { removing = null }) },
            containerColor = colors.creamSurface,
            titleContentColor = colors.brownPrimary,
            textContentColor = colors.textDark,
        )
    }
}
