package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.Attachment
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.query.ForumAttachmentQuery
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

const val READER_FILE_LIMIT = 32 * 1024 * 1024
const val READER_SLICE_LIMIT = 4 * 1024 * 1024

/** Write to the platform's private staging file. Only a completely verified download may be exported. */
suspend fun ThreadRepository.downloadReaderAttachment(
    post: Post,
    file: Attachment,
    segmented: Boolean = false,
    write: suspend (ByteArray) -> Unit,
): YamiboResult<Unit> {
    if (!post.isReadable() || post.pid.value <= 0 || file.aid.value <= 0 || file.fileSize < 0 ||
        !file.canDownload || file !in post.attachments
    ) return invalidRequest()
    val revision = UserStore.accountRevision
    val partial = file.fileSize > READER_FILE_LIMIT || segmented && file.fileSize > 0
    var offset = 0L
    var type: String? = null
    do {
        currentCoroutineContext().ensureActive()
        if (UserStore.accountRevision != revision) return YamiboResult.Failure("Login changed during request")
        val size = if (partial) minOf(READER_SLICE_LIMIT.toLong(), file.fileSize - offset).toInt() else READER_FILE_LIMIT
        val range = if (partial) offset until offset + size else null
        val result = fetchForumAttachment(
            ForumAttachmentQuery(file.aid, size, post.pid, noThumb = true, noUpdate = offset > 0, range = range),
        )
        if (result !is YamiboResult.Success) {
            // The SDK enforces Content-Range, the expected status, and a bounded response before returning bytes.
            if (partial && result is YamiboResult.Failure && result.reason == "Invalid REST response") {
                return YamiboResult.Failure(i18n("伺服器不支援分段下載，或附件內容已變更。請重新載入樓層。"))
            }
            return result.mapSuccess { }
        }
        val response = result.value
        if (response.range != range || response.totalSize != file.fileSize ||
            (type != null && type != response.contentType) ||
            response.bytes.size.toLong() != (if (partial) size.toLong() else file.fileSize)
        ) return YamiboResult.Failure(i18n("附件內容已變更，請重新載入樓層。"))
        if (UserStore.accountRevision != revision) return YamiboResult.Failure("Login changed during request")
        type = response.contentType
        write(response.bytes)
        offset += response.bytes.size
    } while (offset < file.fileSize)
    return if (UserStore.accountRevision == revision) YamiboResult.Success(Unit)
    else YamiboResult.Failure("Login changed during request")
}
