package me.thenano.yamibo.yamibo_app.util

import io.github.littlesurvival.core.YamiboResult
import kotlin.coroutines.cancellation.CancellationException
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import okio.FileSystem
import okio.Path.Companion.toPath
import okio.Source
import okio.buffer
import okio.use

/** UploadFile takes a defensive copy. Bound even unknown-length document providers before copying. */
internal fun readPickedFile(
    maxBytes: Long?,
    memoryLimit: Long,
    open: () -> Pair<String, Source>,
): YamiboResult<Pair<String, ByteArray>> {
    val limit = minOf(maxBytes ?: memoryLimit, memoryLimit).coerceAtLeast(0)
    return try {
        val (name, source) = open()
        source.buffer().use { input ->
            when {
                input.request(limit + 1) -> YamiboResult.Failure(i18n("檔案超過大小限制（{} 位元組）", limit))
                input.exhausted() -> YamiboResult.Failure(i18n("檔案內容為空"))
                else -> YamiboResult.Success(documentName(name) to input.readByteArray())
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        YamiboResult.Failure(i18n("無法讀取檔案，請重新選擇"))
    }
}

fun documentName(value: String): String = value.substringAfterLast('/').substringAfterLast('\\')
    .filterNot { it.isISOControl() || it == '"' }
    .trim().takeUnless { it.isEmpty() || it == "." || it == ".." } ?: "attachment"

typealias AttachmentContent = suspend (suspend (ByteArray) -> Unit) -> YamiboResult<Unit>

/** Never offer an incomplete file when a range fails or the active account changes. */
internal suspend fun stageAttachment(
    tmp: String,
    name: String,
    content: AttachmentContent,
    export: suspend (String) -> Boolean,
): YamiboResult<Boolean> {
    val fs = FileSystem.SYSTEM
    val directory = tmp.toPath() / Uuid.random().toString()
    val path = directory / documentName(name)
    val revision = UserStore.accountRevision
    try {
        val result = withContext(Dispatchers.IO) {
            fs.createDirectory(directory)
            fs.sink(path).buffer().use { sink ->
                content { bytes ->
                    currentCoroutineContext().ensureActive()
                    sink.write(bytes)
                }
            }
        }
        return when (result) {
            is YamiboResult.Success -> if (revision == UserStore.accountRevision) {
                YamiboResult.Success(export(path.toString()))
            } else YamiboResult.Failure(i18n("登入帳號已變更"))
            is YamiboResult.Failure -> result
            is YamiboResult.ApiFailure -> result
            is YamiboResult.WafChallenge -> result
        }
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            fs.delete(path, mustExist = false)
            fs.delete(directory, mustExist = false)
        }
    }
}
