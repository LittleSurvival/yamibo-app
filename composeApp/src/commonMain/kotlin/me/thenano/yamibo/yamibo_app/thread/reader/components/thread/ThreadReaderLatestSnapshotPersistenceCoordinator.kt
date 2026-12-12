package me.thenano.yamibo.yamibo_app.thread.reader.components.thread

import io.github.littlesurvival.dto.value.TagId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.Logger
import me.thenano.yamibo.yamibo_app.repository.ChapterStateRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadReadingHistory
import me.thenano.yamibo.yamibo_app.thread.reader.components.overlay.ReaderProgressCoordinator
import kotlin.time.Duration.Companion.milliseconds

/** A scheduled write only claims its own snapshot. Flush also waits for any write already in flight. */
internal class ThreadReaderLatestSnapshotPersistenceCoordinator<T, K>(
    private val scope: CoroutineScope,
    private val quietPeriodMillis: Long,
    private val semanticKey: (T) -> K,
    private val persist: suspend (T) -> Unit,
    private val waitForQuietPeriod: suspend (Long) -> Unit = { delay(it.milliseconds) },
) {
    private class Pending<T, K>(val value: T, val key: K)

    private val stateMutex = Mutex()
    private val writeMutex = Mutex()
    private var pending: Pending<T, K>? = null
    private var scheduledWrite: Job? = null
    private var lastPersisted: Pending<T, K>? = null

    suspend fun submit(snapshot: T) {
        stateMutex.withLock {
            val key = semanticKey(snapshot)
            val previous = pending
            if (previous == null && lastPersisted?.key == key) return
            if (previous != null && previous.key == key && scheduledWrite != null) return
            // A catalog retry must retain the same visit time as its successful history row.
            val next = previous?.takeIf { it.key == key } ?: Pending(snapshot, key)
            pending = next
            scheduledWrite?.cancel()
            scheduledWrite = scope.launch {
                waitForQuietPeriod(quietPeriodMillis)
                persistPending(next)
            }
        }
    }

    suspend fun flush() = persistPending(null)

    suspend fun cancelPending() {
        stateMutex.withLock {
            scheduledWrite?.cancel()
            scheduledWrite = null
            pending = null
        }
    }

    /** Serialize an explicit history deletion behind a write that has already reached storage. */
    suspend fun reset(clear: suspend () -> Unit) {
        cancelPending()
        writeMutex.withLock {
            stateMutex.withLock { lastPersisted = null }
            clear()
        }
    }

    private suspend fun persistPending(expected: Pending<T, K>?) {
        writeMutex.withLock {
            val current = stateMutex.withLock {
                if (expected != null && pending !== expected) return
                if (expected == null) scheduledWrite?.cancel()
                scheduledWrite = null
                val item = pending ?: return
                if (lastPersisted?.key == item.key) {
                    pending = null
                    return
                }
                // A partial commit may already have changed the previously durable position.
                lastPersisted = null
                item
            }
            try {
                persist(current.value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Keep the failed item available for the next submission or explicit flush.
                // A newer submission already replaced it and must win.
                Logger.e("ThreadReader", "Reading progress was not fully persisted", failure)
                return
            }
            stateMutex.withLock {
                lastPersisted = current
                if (pending === current) pending = null
            }
        }
    }
}

internal data class ReaderPersistenceSnapshot(
    val history: ThreadReadingHistory?,
    val progressUpdates: List<ChapterStateRepository.ProgressUpdate>,
    val crossedRevision: Long,
    val includeCatalog: Boolean = true,
) {
    fun semanticKey() = copy(history = history?.copy(lastVisitTime = 0L))
}

/** Retain acknowledgements for one position only. A failed destination never acknowledges a write. */
internal class ReaderWriteReceipts<K : Any> {
    private var current: K? = null
    private val completed = mutableSetOf<Destination>()

    enum class Destination { History, Tag, Rss, Chapters, Cover }

    fun reset() {
        current = null
        completed.clear()
    }

    suspend fun write(key: K, block: suspend Attempt.() -> Unit) {
        if (current != key) {
            completed.clear()
            current = key
        }
        val attempt = Attempt(completed)
        attempt.block()
        attempt.failure?.let { throw it }
    }

    class Attempt(private val completed: MutableSet<Destination>) {
        var failure: Exception? = null
            private set

        fun saved(destination: Destination): Boolean = destination in completed

        suspend fun save(destination: Destination, operation: suspend () -> Unit) {
            if (destination in completed) return
            try {
                operation()
                completed += destination
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (failure == null) failure = error else failure?.addSuppressed(error)
            }
        }
    }
}

internal class ReaderSnapshotWriter(
    private val readHistoryRepo: ReadHistoryRepository,
    private val progressCoordinator: ReaderProgressCoordinator,
    private val catalogTagId: TagId?,
    private val catalogTagName: String?,
    private val catalogTagPage: Int?,
    private val catalogRssSubscriptionId: Long?,
    private val catalogRssTitle: String?,
    private val catalogRssQuery: String?,
    private val catalogRssPage: Int?,
    private val currentCover: () -> String? = { null },
) {
    private val receipts = ReaderWriteReceipts<ReaderPersistenceSnapshot>()

    fun reset() = receipts.reset()

    suspend fun persist(snapshot: ReaderPersistenceSnapshot) {
        // Only a retry of the very same visit may reuse a successful destination. After A→B→A
        // the position can match an interrupted A while its catalog timestamp is already new.
        val catalogCover = snapshot.history?.threadCover ?: currentCover()
        receipts.write(snapshot) {
            val history = snapshot.history
            if (history != null) withContext(Dispatchers.Default) {
                save(ReaderWriteReceipts.Destination.History) { readHistoryRepo.savePosition(history) }
                if (snapshot.includeCatalog && catalogTagId != null && catalogTagName != null && catalogTagPage != null) {
                    save(ReaderWriteReceipts.Destination.Tag) {
                        readHistoryRepo.saveTagCatalogThreadHistory(
                            ReadHistoryRepository.TagCatalogReadingHistory(
                                tagId = catalogTagId,
                                tagName = catalogTagName,
                                tagPage = catalogTagPage,
                                threadId = history.threadId,
                                threadTitle = history.threadName,
                                threadPage = history.page,
                                postId = history.postId,
                                postTitle = history.postTitle,
                                authorId = history.authorId,
                                anchorPostId = history.anchorPostId,
                                anchorPostRatio = history.anchorPostRatio,
                                anchorBlockId = history.anchorBlockId,
                                anchorBlockType = history.anchorBlockType,
                                anchorBlockRatio = history.anchorBlockRatio,
                                viewportHeight = history.viewportHeight,
                                firstVisibleItemIndex = history.firstVisibleItemIndex,
                                firstVisibleItemOffset = history.firstVisibleItemOffset,
                                lastVisitTime = history.lastVisitTime,
                                coverUrl = catalogCover,
                            )
                        )
                    }
                }
                if (snapshot.includeCatalog && catalogRssSubscriptionId != null && catalogRssTitle != null && catalogRssPage != null) {
                    save(ReaderWriteReceipts.Destination.Rss) {
                        readHistoryRepo.saveRssCatalogThreadHistory(
                            ReadHistoryRepository.RssCatalogReadingHistory(
                                subscriptionId = catalogRssSubscriptionId,
                                subscriptionTitle = catalogRssTitle,
                                subscriptionQuery = catalogRssQuery ?: catalogRssTitle,
                                subscriptionPage = catalogRssPage,
                                threadId = history.threadId,
                                threadTitle = history.threadName,
                                threadPage = history.page,
                                postId = history.postId,
                                postTitle = history.postTitle,
                                authorId = history.authorId,
                                anchorPostId = history.anchorPostId,
                                anchorPostRatio = history.anchorPostRatio,
                                anchorBlockId = history.anchorBlockId,
                                anchorBlockType = history.anchorBlockType,
                                anchorBlockRatio = history.anchorBlockRatio,
                                viewportHeight = history.viewportHeight,
                                firstVisibleItemIndex = history.firstVisibleItemIndex,
                                firstVisibleItemOffset = history.firstVisibleItemOffset,
                                lastVisitTime = history.lastVisitTime,
                                coverUrl = catalogCover,
                            )
                        )
                    }
                }
            }
            // ReaderProgressCoordinator's pending posts and submitted states belong to the UI thread.
            save(ReaderWriteReceipts.Destination.Chapters) {
                progressCoordinator.applyProgress(snapshot.progressUpdates)
            }
        }
    }
}
