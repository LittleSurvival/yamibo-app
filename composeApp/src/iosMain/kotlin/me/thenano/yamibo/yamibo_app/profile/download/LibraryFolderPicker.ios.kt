package me.thenano.yamibo.yamibo_app.profile.download

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.uikit.LocalUIViewController
import me.thenano.yamibo.yamibo_app.repository.download.retainLibraryTransferFolder
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.NSObject

@Composable
internal actual fun rememberLibraryFolderPicker(onPicked: (String, String) -> Unit): () -> Unit {
    val controller = LocalUIViewController.current
    val callback = rememberUpdatedState(onPicked)
    val delegate = remember {
        object : NSObject(), UIDocumentPickerDelegateProtocol {
            override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
                val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL ?: return
                callback.value(retainLibraryTransferFolder(url), url.lastPathComponent.orEmpty())
            }
        }
    }
    return {
        val picker = UIDocumentPickerViewController(
            documentTypes = listOf("public.folder"),
            inMode = UIDocumentPickerMode.UIDocumentPickerModeOpen,
        )
        picker.delegate = delegate
        var presenter = controller
        while (true) presenter = presenter.presentedViewController ?: break
        presenter.presentViewController(picker, animated = true, completion = null)
    }
}
