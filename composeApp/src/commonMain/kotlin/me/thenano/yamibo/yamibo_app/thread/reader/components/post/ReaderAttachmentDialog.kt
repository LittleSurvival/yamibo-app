package me.thenano.yamibo.yamibo_app.thread.reader.components.post

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Attachment
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.query.ForumImageQuery
import io.github.littlesurvival.dto.query.ForumImageType
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.rememberAttachmentStreamSaver
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.thread.READER_FILE_LIMIT
import me.thenano.yamibo.yamibo_app.repository.thread.READER_SLICE_LIMIT
import me.thenano.yamibo.yamibo_app.repository.thread.downloadReaderAttachment
import me.thenano.yamibo.yamibo_app.repository.thread.readerText
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderDialog

@Composable
internal fun ReaderAttachmentDialog(
    post: Post,
    initial: Attachment?,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
) {
    val files = remember(post) { post.attachments.filter { it.canDownload && it.aid.value > 0 } }
    val save = rememberAttachmentStreamSaver()
    var selected by remember { mutableStateOf(initial?.takeIf { it in files } ?: files.singleOrNull()) }
    val file = selected
    if (file == null) {
        ReaderDialog(i18n("附件"), onDismiss) {
            files.forEach { item ->
                YamiboActionChip(item.filename.ifBlank { i18n("附件 {}", item.aid.value) }, { selected = item })
            }
        }
        return
    }
    key(file.aid) {
        val revision = remember { UserStore.accountRevision }
        val threads = LocalThreadRepository.current
        val errors = LocalForumErrorMessageResolver.current
        val scope = rememberCoroutineScope()
        var preview by remember { mutableStateOf<ByteArray?>(null) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<String?>(null) }
        var refreshRequired by remember { mutableStateOf(false) }
        var partial by remember { mutableStateOf(file.fileSize > READER_FILE_LIMIT) }
        val name = file.filename.substringAfterLast('/').substringAfterLast('\\').trim()
            .takeUnless { it.isBlank() || it == "." || it == ".." } ?: "attachment-${file.aid.value}"

        fun request(image: ForumImageQuery) {
            if (busy || refreshRequired || revision != UserStore.accountRevision) return
            busy = true
            val retry = error != null
            error = null
            scope.launch {
                try {
                    val result = threads.fetchForumImage(if (retry) image.copy(noCache = true) else image)
                    if (revision != UserStore.accountRevision) return@launch
                    if (result !is YamiboResult.Success) {
                        refreshRequired = result is YamiboResult.ApiFailure && result.statusCode in setOf(403, 416)
                        error = i18n(errors.resolve(result))
                        return@launch
                    }
                    preview = result.value.bytes
                } finally {
                    busy = false
                }
            }
        }

        ReaderDialog(
            title = i18n("附件"),
            onDismiss = onDismiss,
            error = error,
            confirm = {
                if (refreshRequired) {
                    YamiboActionChip(i18n("重新載入樓層"), onRefresh)
                } else {
                    YamiboPrimaryButton(i18n("下載原檔"), i18n("讀取中"), true, busy, {
                        if (revision == UserStore.accountRevision) save(name) { write ->
                            val result = threads.downloadReaderAttachment(post, file, partial, write)
                            if (result !is YamiboResult.Success) {
                                refreshRequired = result is YamiboResult.ApiFailure && result.statusCode in setOf(403, 416)
                                error = i18n(errors.resolve(result))
                            } else error = null
                            result
                        }
                    })
                }
            },
        ) {
            if (files.size > 1) YamiboActionChip(i18n("所有附件"), { selected = null }, enabled = !busy)
            Text(name)
            if (error != null && !refreshRequired) {
                YamiboActionChip(i18n("重新載入樓層"), onRefresh, enabled = !busy)
            }
            Text(file.fileSizeText?.takeIf { it.isNotBlank() } ?: "${file.fileSize} B")
            if (file.description.isNotBlank()) Text(file.description.readerText())
            if (file.isImage) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YamiboActionChip(i18n("縮圖"), {
                        request(ForumImageQuery(file.aid, READER_SLICE_LIMIT, post.pid, type = ForumImageType.FixNone))
                    }, enabled = !busy && !refreshRequired)
                    YamiboActionChip(i18n("適合寬度"), {
                        request(ForumImageQuery(file.aid, READER_SLICE_LIMIT, post.pid, 800, 800, ForumImageType.FixWr))
                    }, enabled = !busy && !refreshRequired)
                    YamiboActionChip(i18n("原圖"), {
                        request(ForumImageQuery(file.aid, READER_FILE_LIMIT, post.pid, 0, 0))
                    }, enabled = !busy && !refreshRequired && file.fileSize <= READER_FILE_LIMIT)
                }
                preview?.let { bytes ->
                    val context = LocalPlatformContext.current
                    val model = remember(bytes, context) {
                        ImageRequest.Builder(context).data(bytes)
                            .memoryCachePolicy(CachePolicy.DISABLED).diskCachePolicy(CachePolicy.DISABLED).build()
                    }
                    AsyncImage(
                        model = model,
                        contentDescription = name,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        onError = { error = i18n("圖片載入失敗") },
                    )
                }
            }
            if (file.fileSize > READER_FILE_LIMIT) {
                Text(i18n("將分段下載，完整驗證後才會開啟儲存視窗。"))
            } else if (file.fileSize > READER_SLICE_LIMIT) {
                YamiboActionChip(i18n("分段下載"), { partial = !partial }, partial, !busy)
            }
        }
    }
}
