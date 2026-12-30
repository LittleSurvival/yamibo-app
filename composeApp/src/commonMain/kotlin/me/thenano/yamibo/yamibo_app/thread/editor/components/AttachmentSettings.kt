package me.thenano.yamibo.yamibo_app.thread.editor.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.EditorAttachment
import io.github.littlesurvival.dto.payload.AttachmentMetadata
import io.github.littlesurvival.dto.query.ForumImageQuery
import io.github.littlesurvival.dto.value.AttachmentId
import io.github.littlesurvival.dto.value.PostId
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.editor.ForumEditorState

@Composable
internal fun AttachmentPreview(id: AttachmentId, pid: PostId?) {
    val repository = LocalThreadRepository.current
    val context = LocalPlatformContext.current
    var retry by remember(id, pid) { mutableIntStateOf(0) }
    var request by remember(id, pid, retry) { mutableStateOf<ImageRequest?>(null) }
    var failed by remember(id, pid, retry) { mutableStateOf(false) }
    LaunchedEffect(id, pid, retry) {
        when (val result = repository.fetchForumImage(ForumImageQuery(id, maxBytes = 4 * 1024 * 1024, postId = pid))) {
            is YamiboResult.Success -> request = ImageRequest.Builder(context)
                .data(result.value.bytes)
                .diskCachePolicy(CachePolicy.DISABLED)
                .memoryCachePolicy(CachePolicy.DISABLED)
                .build()
            else -> failed = true
        }
    }
    if (failed) {
        YamiboActionChip(i18n("重試載入圖片"), { retry++ })
    } else {
        AsyncImage(
            model = request, contentDescription = null,
            modifier = Modifier.fillMaxWidth().height(110.dp), onError = { if (request != null) failed = true },
        )
    }
}

@Composable
internal fun AttachmentSettings(state: ForumEditorState, file: EditorAttachment, onDismiss: () -> Unit) {
    val colors = YamiboTheme.colors
    val changes = state.files.metadata
    val previous = changes[file.aid]
    val maxPrice = (state.editor.maxPrice ?: 0).coerceIn(0, 65535)
    val canSetPermission = state.editor.allowSetAttachmentPermission == true
    var description by remember { mutableStateOf(previous?.description ?: file.description.orEmpty()) }
    var price by remember { mutableStateOf((previous?.price ?: file.price)?.toString().orEmpty()) }
    var access by remember { mutableStateOf((previous?.readPermission ?: file.readPermission)?.toString().orEmpty()) }
    val newPrice = price.toIntOrNull()?.takeIf { maxPrice > 0 && it != file.price }
    val newAccess = access.toIntOrNull()?.takeIf { canSetPermission && it != file.readPermission }
    val newDescription = description.takeIf { it != file.description.orEmpty() }
    val priceError = maxPrice > 0 && price.isNotEmpty() && price != file.price?.toString() &&
        (price.toIntOrNull() ?: -1) !in 0..maxPrice
    val accessError = canSetPermission && access.isNotEmpty() && (access.toIntOrNull() ?: -1) !in 0..255

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(file.filename) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                YamiboTextField(description, { description = it }, i18n("附件說明"), Modifier.fillMaxWidth())
                if (maxPrice > 0) YamiboTextField(
                    price, { price = it }, i18n("附件售價（上限 {}）", maxPrice), Modifier.fillMaxWidth(),
                    isError = priceError, keyboardOptions = numericKeyboard,
                )
                if (canSetPermission) YamiboTextField(
                    access, { access = it }, i18n("閱讀權限（0 至 255）"), Modifier.fillMaxWidth(),
                    isError = accessError, keyboardOptions = numericKeyboard,
                )
                if (maxPrice > 0 || canSetPermission) Text(i18n("數值留空會保留原設定，填入 0 可清除。"))
            }
        },
        confirmButton = {
            YamiboActionChip(i18n("套用"), {
                if (newDescription == null && newPrice == null && newAccess == null) {
                    changes.remove(file.aid)
                } else {
                    changes[file.aid] = AttachmentMetadata(file.aid, newDescription, newPrice, newAccess)
                }
                onDismiss()
            }, selected = true, enabled = !priceError && !accessError)
        },
        dismissButton = { YamiboActionChip(i18n("取消"), onDismiss) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.brownPrimary,
        textContentColor = colors.textDark,
    )
}
