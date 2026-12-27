package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.page.ComicChapter
import io.github.littlesurvival.dto.page.ComicImage
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import me.thenano.yamibo.yamibo_app.repository.download.DailyDownloadQuota
import me.thenano.yamibo.yamibo_app.repository.download.DownloadLibraryExport
import me.thenano.yamibo.yamibo_app.repository.download.DownloadQueueEntry
import me.thenano.yamibo.yamibo_app.repository.download.DownloadQueueSummary
import me.thenano.yamibo.yamibo_app.repository.download.DownloadStatus
import me.thenano.yamibo.yamibo_app.repository.download.DownloadTaskKey
import me.thenano.yamibo.yamibo_app.repository.download.DownloadedContentGroup
import me.thenano.yamibo.yamibo_app.repository.download.DownloadedContentSummary
import me.thenano.yamibo.yamibo_app.repository.download.MissingThreadImage
import me.thenano.yamibo.yamibo_app.repository.download.RssMangaChapterDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.RssMangaChapterManifest
import me.thenano.yamibo.yamibo_app.repository.download.TagMangaChapterDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.TagMangaChapterManifest
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadManifest
import okio.Source

interface DownloadRepository {
    val queue: StateFlow<List<DownloadQueueEntry>>
    val dailyQuota: StateFlow<DailyDownloadQuota>
    suspend fun refreshDailyQuota()
    suspend fun exportDownloadLibrary(): DownloadLibraryExport
    suspend fun copyDownloadLibrary(folder: String): Int
    suspend fun importDownloadLibrary(folder: String, recoveryCode: String): Int

    suspend fun openArchivedImage(uri: String): Source
    suspend fun archivedImageSource(uri: String): String?
    suspend fun migrateImages(removeCorruptCbz: Boolean = false, onCorruptRemoved: () -> Unit = {}, onProgress: (Int, Int) -> Unit): Map<DownloadTaskKey, Throwable>
    suspend fun isStorageReady(): Boolean
    suspend fun getSummary(): DownloadQueueSummary
    suspend fun getDownloadedContentSummary(): DownloadedContentSummary
    suspend fun getDownloadedContentGroups(forceRefresh: Boolean = false): List<DownloadedContentGroup>
    suspend fun getStatus(key: ThreadPageDownloadKey): DownloadStatus
    suspend fun getStatus(key: TagMangaChapterDownloadKey): DownloadStatus
    suspend fun getStatus(key: RssMangaChapterDownloadKey): DownloadStatus
    suspend fun getDownloadedPage(key: ThreadPageDownloadKey): ThreadPage?
    /** True for a verified complete author scope, false for a locally readable subset. */
    suspend fun chapterAvailability(
        chapters: List<ComicChapter>,
        authors: Map<ThreadId, UserId> = emptyMap(),
    ): Map<ThreadId, Boolean>
    /** Pages already listed in the open legacy download folder, scoped to this thread and projection. */
    suspend fun listedReaderPages(tid: ThreadId, author: UserId?): List<Int>
    suspend fun downloadedPageForPost(tid: ThreadId, author: UserId?, pid: PostId): Int?
    /** Observe only the durable local copy. Collecting never contacts the image host. */
    fun observeLocalImage(image: MissingThreadImage): Flow<String?>
    /** Fetch and persist one missing image after an explicit reader action. */
    suspend fun retryImage(image: MissingThreadImage, failedLocalUri: String? = null): Result<String>
    suspend fun retryArchivedImage(uri: String, failedLocalUri: String = uri): Result<String>
    suspend fun updateDownloadedPage(key: ThreadPageDownloadKey, page: ThreadPage): Boolean
    suspend fun getManifest(key: ThreadPageDownloadKey): ThreadPageDownloadManifest?
    suspend fun getTagMangaChapterImages(key: TagMangaChapterDownloadKey): List<String>?
    suspend fun getTagMangaManifest(key: TagMangaChapterDownloadKey): TagMangaChapterManifest?
    suspend fun getRssMangaChapterImages(key: RssMangaChapterDownloadKey): List<String>?
    suspend fun getRssMangaManifest(key: RssMangaChapterDownloadKey): RssMangaChapterManifest?
    suspend fun enqueuePage(tid: ThreadId, title: String, authorId: UserId?, page: Int): Result<Unit>
    suspend fun enqueueThread(tid: ThreadId, title: String, authorId: UserId?): Result<Unit>
    suspend fun enqueueThreadExceptLastPage(tid: ThreadId, title: String, authorId: UserId?): Result<Unit>
    suspend fun enqueueTagMangaChapter(tagId: TagId, tagName: String, thread: ThreadSummary, tagPage: Int): Result<Unit>
    suspend fun enqueueTagMangaCurrentPage(tagId: TagId, tagName: String, threads: List<ThreadSummary>, tagPage: Int): Result<Unit>
    suspend fun enqueueTagMangaAllPages(tagId: TagId, tagName: String): Result<Unit>
    suspend fun enqueueRssMangaChapter(subscriptionId: Long, title: String, query: String, thread: ThreadSummary, page: Int): Result<Unit>
    suspend fun enqueueRssMangaCurrentPage(subscriptionId: Long, title: String, query: String, threads: List<ThreadSummary>, page: Int): Result<Unit>
    suspend fun enqueueRssMangaAllPages(subscriptionId: Long, title: String, query: String): Result<Unit>
    suspend fun refreshPage(tid: ThreadId, title: String, authorId: UserId?, page: Int): YamiboResult<ThreadPage>
    suspend fun refreshTagMangaChapter(key: TagMangaChapterDownloadKey): YamiboResult<List<ComicImage>>
    suspend fun refreshRssMangaChapter(key: RssMangaChapterDownloadKey): YamiboResult<List<ComicImage>>
    suspend fun markThreadUpdateAvailable(tid: ThreadId, authorId: UserId? = null)
    suspend fun removeItems(keys: Set<DownloadTaskKey>, tasksOnly: Boolean, onProgress: (Int) -> Unit = {}): Map<DownloadTaskKey, Throwable>
    suspend fun clearPage(key: ThreadPageDownloadKey): Result<Unit>
    suspend fun clearThread(key: ThreadPageDownloadKey): Result<Unit>
    suspend fun clearTagMangaChapter(key: TagMangaChapterDownloadKey): Result<Unit>
    suspend fun clearTagManga(tagId: TagId): Result<Unit>
    suspend fun clearRssMangaChapter(key: RssMangaChapterDownloadKey): Result<Unit>
    suspend fun clearRssManga(subscriptionId: Long): Result<Unit>
    /** Cancel an unfinished task without deleting already downloaded content. */
    suspend fun removeTask(key: DownloadTaskKey): Result<Unit>

    suspend fun retry(key: DownloadTaskKey): Result<Unit>
    fun pauseAll()
    fun resumeAll()
}
