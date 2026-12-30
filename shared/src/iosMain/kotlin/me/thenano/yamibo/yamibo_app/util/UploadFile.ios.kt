package me.thenano.yamibo.yamibo_app.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL

suspend fun readUpload(url: NSURL, maxBytes: Long?) = withContext(Dispatchers.IO) {
    val scoped = url.startAccessingSecurityScopedResource()
    try {
        readPickedFile(maxBytes, 64L * 1024 * 1024) {
            val path = checkNotNull(url.path).toPath()
            path.name to FileSystem.SYSTEM.source(path)
        }
    } finally {
        if (scoped) url.stopAccessingSecurityScopedResource()
    }
}

suspend fun exportAttachment(name: String, content: AttachmentContent, present: suspend (NSURL) -> Boolean) =
    stageAttachment(NSTemporaryDirectory(), name, content) { path -> present(NSURL.fileURLWithPath(path)) }
