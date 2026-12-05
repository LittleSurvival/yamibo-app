package me.thenano.yamibo.yamibo_app.profile.download

import androidx.compose.runtime.Composable
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

@Composable
internal actual fun rememberLibraryFolderPicker(onPicked: (String, String) -> Unit): () -> Unit {
    // Temporary grant lasts while the activity task is alive. Leave the configured storage grant unchanged.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onPicked(uri.toString(), DocumentsContract.getTreeDocumentId(uri))
    }
    return { launcher.launch(null) }
}
