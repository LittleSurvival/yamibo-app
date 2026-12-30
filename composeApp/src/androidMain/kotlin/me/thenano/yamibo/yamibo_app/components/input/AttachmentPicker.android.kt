package me.thenano.yamibo.yamibo_app.components.input

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.AttachmentContent
import me.thenano.yamibo.yamibo_app.util.documentName
import me.thenano.yamibo.yamibo_app.util.exportAttachment
import me.thenano.yamibo.yamibo_app.util.readUpload

@Composable
internal actual fun rememberUploadBytesPicker(
    imagesOnly: Boolean,
    maxBytes: Long?,
    onPicked: (String, ByteArray) -> Unit,
): () -> Unit {
    val resolver = LocalContext.current.contentResolver
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    val callback by rememberUpdatedState(onPicked)
    var revision by remember { mutableStateOf<Long?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val account = revision
        revision = null
        if (uri != null && account == UserStore.accountRevision) scope.launch {
            val result = resolver.readUpload(uri, maxBytes)
            if (account != UserStore.accountRevision) return@launch
            if (result is YamiboResult.Success) callback(result.value.first, result.value.second)
            else feedback.post(result.message())
        }
    }
    return {
        if (revision == null) {
            revision = UserStore.accountRevision
            try {
                picker.launch(arrayOf(if (imagesOnly) "image/*" else "*/*"))
            } catch (_: ActivityNotFoundException) {
                revision = null
                feedback.post(i18n("無法開啟檔案選擇器"))
            }
        }
    }
}

@Composable
internal actual fun rememberDocumentExport(): suspend (String, AttachmentContent) -> YamiboResult<Boolean> {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        pending?.complete(uri)
    }
    return { name, content ->
        context.exportAttachment(name, content) {
            val selected = CompletableDeferred<Uri?>()
            pending = selected
            try {
                picker.launch(documentName(name))
                selected.await()
            } finally {
                pending = null
            }
        }
    }
}
