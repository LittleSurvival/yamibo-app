package me.thenano.yamibo.yamibo_app.util

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import okio.source

suspend fun ContentResolver.readUpload(uri: Uri, maxBytes: Long?) = withContext(Dispatchers.IO) {
    readPickedFile(maxBytes, Runtime.getRuntime().maxMemory() / 5) {
        val name = query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        } ?: uri.lastPathSegment.orEmpty()
        name to checkNotNull(openInputStream(uri)).source()
    }
}

suspend fun Context.exportAttachment(name: String, content: AttachmentContent, pick: suspend () -> Uri?) =
    stageAttachment(cacheDir.absolutePath, name, content) { path ->
        val revision = UserStore.accountRevision
        val uri = pick() ?: return@stageAttachment false
        if (revision != UserStore.accountRevision) return@stageAttachment false
        withContext(Dispatchers.IO) {
            checkNotNull(contentResolver.openOutputStream(uri, "wt")).use { output ->
                File(path).inputStream().use { input -> input.copyTo(output) }
            }
        }
        true
    }
