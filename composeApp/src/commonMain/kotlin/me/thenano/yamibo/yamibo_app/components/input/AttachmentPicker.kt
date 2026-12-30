package me.thenano.yamibo.yamibo_app.components.input

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.payload.UploadFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.util.AttachmentContent

@Composable
internal fun rememberUploadPicker(
    imagesOnly: Boolean = false,
    maxBytes: Long? = null,
    onPicked: (UploadFile) -> Unit,
): () -> Unit = rememberUploadBytesPicker(imagesOnly, maxBytes) { name, bytes ->
    onPicked(UploadFile(name, bytes))
}

@Composable
internal expect fun rememberUploadBytesPicker(
    imagesOnly: Boolean = false,
    maxBytes: Long? = null,
    onPicked: (String, ByteArray) -> Unit,
): () -> Unit

@Composable
internal expect fun rememberDocumentExport(): suspend (String, AttachmentContent) -> YamiboResult<Boolean>

@Composable
internal fun rememberAttachmentSaver(): (String, ByteArray) -> Unit {
    val save = rememberAttachmentStreamSaver()
    return { name, bytes ->
        save(name) { write ->
            write(bytes)
            YamiboResult.Success(Unit)
        }
    }
}

@Composable
internal fun rememberAttachmentStreamSaver(): (String, AttachmentContent) -> Unit {
    val export = rememberDocumentExport()
    val feedback = LocalAppFeedbackController.current
    val errors = LocalForumErrorMessageResolver.current
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf<Job?>(null) }
    val colors = YamiboTheme.colors
    if (active != null) {
        AlertDialog(
            title = { Text(i18n("正在儲存附件")) },
            confirmButton = { YamiboActionChip(i18n("取消"), { active?.cancel() }) },
            onDismissRequest = {},
            containerColor = colors.creamSurface,
            titleContentColor = colors.textStrong,
            textContentColor = colors.textOnSurface,
        )
    }
    return { name, content ->
        if (active == null) {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    when (val result = export(name, content)) {
                        is YamiboResult.Success -> if (result.value) feedback.post(i18n("附件已儲存"))
                        else -> feedback.post(i18n(errors.resolve(result)))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    feedback.post(i18n("無法儲存附件，請重試"))
                } finally {
                    active = null
                }
            }
            active = job
            job.start()
        }
    }
}
