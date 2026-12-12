package me.thenano.yamibo.yamibo_app.repository.download

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.RssSearchSubscriptionRepository
import me.thenano.yamibo.yamibo_app.repository.TagRepository
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.settings.AppSettingsRepository
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.store.settings.SettingsStore
import okio.Path
import kotlin.concurrent.Volatile

fun interface DownloadBackgroundController {
    fun onQueueChanged(entries: List<DownloadQueueEntry>)

    companion object {
        val None = DownloadBackgroundController { }
    }
}

internal class DownloadSources(
    val threads: ThreadRepository,
    val tags: TagRepository?,
    val rss: RssSearchSubscriptionRepository?,
)

/** The queue, its writer and its account observer live for the app process. */
object DownloadRuntime {
    private val lock = SynchronizedObject()
    private var owner: DownloadRepositoryImpl? = null
    val repository: DownloadRepository? get() = synchronized(lock) { owner }

    // Settings registries cache their own values and restart their folder revision at zero.
    private class Folder(val settings: AppSettingsRepository, val offset: Long = 0L) {
        val uri get() = settings.backupFolderUri.getValue()
        val revision get() = offset + settings.backupFolderRevision
    }

    @Volatile private var folder: Folder? = null

    fun acquire(
        settings: AppSettingsRepository,
        settingsStore: SettingsStore,
        accountId: () -> Int,
        threadRepository: ThreadRepository,
        tagRepository: TagRepository,
        rssRepository: RssSearchSubscriptionRepository,
        database: Database,
        cacheDirectory: Path,
        createStorage: (() -> String) -> DownloadStorageProvider,
        createImageFetcher: () -> DownloadImageFetcher,
        backgroundController: DownloadBackgroundController = DownloadBackgroundController.None,
    ): DownloadRepositoryImpl = synchronized(lock) {
        val previous = folder
        if (previous?.settings !== settings) {
            folder = if (previous == null) Folder(settings) else {
                val changed = if (previous.uri == settings.backupFolderUri.getValue()) 0L else 1L
                Folder(settings, previous.revision + changed - settings.backupFolderRevision)
            }
        }
        // Reuse the live caches and RSS state from the current app graph after recreation.
        owner?.let {
            it.sources = DownloadSources(threadRepository, tagRepository, rssRepository)
            return@synchronized it
        }
        DownloadRepositoryImpl(
            settingsStore = settingsStore,
            accountId = accountId,
            accessRevision = { UserStore.accountRevision + checkNotNull(folder).revision },
            threadRepository = threadRepository,
            tagRepository = tagRepository,
            rssRepository = rssRepository,
            storageProvider = createStorage { checkNotNull(folder).uri },
            database = database,
            cacheDirectory = cacheDirectory,
            imageFetcher = createImageFetcher(),
            backgroundController = backgroundController,
        ).also { owner = it }
    }
}
