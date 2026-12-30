package me.thenano.yamibo.yamibo_app.components.input

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.AttachmentContent
import me.thenano.yamibo.yamibo_app.util.exportAttachment
import me.thenano.yamibo.yamibo_app.util.readUpload
import platform.Foundation.NSURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerMode
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.darwin.NSObject

private fun UIViewController.presentPicker(picker: UIDocumentPickerViewController) {
    var presenter = this
    while (true) presenter = presenter.presentedViewController ?: break
    presenter.presentViewController(picker, animated = true, completion = null)
}

@Composable
internal actual fun rememberUploadBytesPicker(
    imagesOnly: Boolean,
    maxBytes: Long?,
    onPicked: (String, ByteArray) -> Unit,
): () -> Unit {
    val controller = LocalUIViewController.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    val callback by rememberUpdatedState(onPicked)
    val limit by rememberUpdatedState(maxBytes)
    val delegate = remember {
        object : NSObject(), UIDocumentPickerDelegateProtocol {
            var revision = 0L
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                val account = revision
                if (account != UserStore.accountRevision) return
                scope.launch {
                    val result = readUpload(url, limit)
                    if (account != UserStore.accountRevision) return@launch
                    if (result is YamiboResult.Success) callback(result.value.first, result.value.second)
                    else feedback.post(result.message())
                }
            }
        }
    }
    return {
        val picker = UIDocumentPickerViewController(
            documentTypes = listOf(if (imagesOnly) "public.image" else "public.data"),
            inMode = UIDocumentPickerMode.UIDocumentPickerModeOpen,
        )
        delegate.revision = UserStore.accountRevision
        picker.delegate = delegate
        controller.presentPicker(picker)
    }
}

@Composable
internal actual fun rememberDocumentExport(): suspend (String, AttachmentContent) -> YamiboResult<Boolean> {
    val controller = LocalUIViewController.current
    val delegate = remember {
        object : NSObject(), UIDocumentPickerDelegateProtocol {
            var pending: CompletableDeferred<Boolean>? = null
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                pending?.complete(didPickDocumentsAtURLs.isNotEmpty())
            }

            override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                pending?.complete(false)
            }
        }
    }
    return { name, content ->
        exportAttachment(name, content) { url ->
            val result = CompletableDeferred<Boolean>()
            delegate.pending = result
            try {
                val picker = UIDocumentPickerViewController(forExportingURLs = listOf(url), asCopy = true)
                picker.delegate = delegate
                controller.presentPicker(picker)
                result.await()
            } finally {
                delegate.pending = null
            }
        }
    }
}
