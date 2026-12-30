package me.thenano.yamibo.yamibo_app.thread.reader.components.post

import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import io.github.littlesurvival.core.YamiboResult
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.thread.PROTECTED_READER_IMAGE
import okio.Buffer

/** Load with the SDK's in-memory permission. No browser cookie or signed URL leaves the client. */
internal class ProtectedPostImageFetcher(private val threads: ThreadRepository) : Fetcher.Factory<Uri> {
    override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? {
        if (data.scheme != PROTECTED_READER_IMAGE.substringBefore(':')) return null
        return Fetcher {
            val result = threads.fetchProtectedReaderImage(data.toString())
            if (result !is YamiboResult.Success) error(i18n("無法載入受保護的圖片，請刷新帖子並確認權限。"))
            val file = result.value
            SourceFetchResult(ImageSource(Buffer().write(file.bytes), options.fileSystem), file.contentType, DataSource.NETWORK)
        }
    }
}
