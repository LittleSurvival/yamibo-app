package me.thenano.yamibo.yamibo_app.repository.appsync

import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.AnyReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ImageReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.RssCatalogReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.RssSearchReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.TagCatalogReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.TagMangaReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadEntryType
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadReadingHistory
import me.thenano.yamibo.yamibo_app.repository.appsync.operation.SyncDomainId
import me.thenano.yamibo.yamibo_app.repository.appsync.operation.SyncEntityId
import me.thenano.yamibo.yamibo_app.repository.appsync.operation.SyncOperationKind
import me.thenano.yamibo.yamibo_app.repository.readhistory.TransactionalReadHistoryRepository
import me.thenano.yamibo.yamibo_app.store.appsync.LocalSyncOperationDraft
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis

internal class OperationRecordingReadHistoryRepository(
    private val delegate: TransactionalReadHistoryRepository,
    private val recorder: AppSyncMutationRecorder,
    private val storageDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ReadHistoryRepository by delegate {
    override suspend fun savePosition(history: ThreadReadingHistory) {
        withContext(storageDispatcher) {
            historyWriteMutex.withLock {
                recorder.recordCommand {
                    val previous = delegate.savePositionSynchronously(history)
                    if (previous != null && previous > history.lastVisitTime) emptyList()
                    else listOf(draft("reading.thread", threadEntityId(history),
                        if (previous == null) SyncOperationKind.Put else SyncOperationKind.Patch, history.fields()))
                }
            }
        }
    }

    override suspend fun deleteHistory(
        tid: ThreadId,
        threadType: ThreadEntryType,
        authorId: UserId?,
    ) = withContext(storageDispatcher) {
        historyWriteMutex.withLock {
            val rows = delegate.threadHistoryForDeletion(tid, threadType, authorId)
            val first = rows.firstOrNull() ?: return@withLock
            recordAuthorizedDeleteBatch(rows.map(::threadDeleteDraft), "reading-history:selected") {
                delegate.deleteHistorySynchronously(first)
            }
        }
    }

    override suspend fun deleteHistoryBatch(items: List<ThreadReadingHistory>) = withContext(storageDispatcher) {
        historyWriteMutex.withLock {
            val drafts = threadDeleteDrafts(items)
            recordAuthorizedDeleteBatch(drafts, "reading-history:selected") {
                delegate.deleteHistoryBatchSynchronously(items)
            }
        }
    }

    override suspend fun deleteAll() = withContext(storageDispatcher) {
        historyWriteMutex.withLock {
            recordAuthorizedDeleteBatch(delegate.allThreadHistoryForDeletion().map(::threadDeleteDraft), "reading-history:all-thread") {
                delegate.deleteAllThreadHistorySynchronously()
            }
        }
    }

    private val historyWriteMutex = Mutex()

    override suspend fun saveImagePosition(history: ImageReadingHistory) {
        withContext(storageDispatcher) {
            historyWriteMutex.withLock {
                recorder.recordCommand {
                    val previous = delegate.saveImagePositionSynchronously(history)
                    if (previous != null && previous > history.lastVisitTime) emptyList()
                    else listOf(draft("reading.image", history.postId.value.toString(),
                        if (previous == null) SyncOperationKind.Put else SyncOperationKind.Patch, history.fields()))
                }
            }
        }
    }

    override suspend fun saveTagMangaReaderModeHistory(
        history: TagMangaReadingHistory,
    ) = withContext(storageDispatcher) {
        val existing = delegate.getTagMangaReaderModeHistoryPosition(history.tagId)
        record(
            "reading.tag-manga",
            history.tagId.value.toString(),
            if (existing == null) SyncOperationKind.Put else SyncOperationKind.Patch,
            history.fields(),
        ) {
            delegate.saveTagMangaReaderModeHistorySynchronously(history)
        }
    }

    override suspend fun deleteMangaTagHistory(tagId: TagId) =
        withContext(storageDispatcher) {
        val existing = delegate.getTagMangaReaderModeHistoryPosition(tagId) ?: return@withContext
        record(
            "reading.tag-manga",
            tagId.value.toString(),
            SyncOperationKind.Delete,
            existing.fields(),
        ) {
            delegate.deleteMangaTagHistorySynchronously(tagId)
        }
    }

    override suspend fun saveTagCatalogThreadHistory(
        history: TagCatalogReadingHistory,
    ) = withContext(storageDispatcher) {
        val existing = delegate.getTagCatalogThreadHistoryPosition(history.tagId)
        recordSynchronous(
            "reading.tag-catalog",
            history.tagId.value.toString(),
            if (existing == null) SyncOperationKind.Put else SyncOperationKind.Patch,
            history.fields(),
        ) {
            delegate.saveTagCatalogThreadHistorySynchronously(history)
        }
    }

    override suspend fun deleteTagCatalogThreadHistory(
        tagId: TagId,
    ) = withContext(storageDispatcher) {
        val existing = delegate.getTagCatalogThreadHistoryPosition(tagId) ?: return@withContext
        record(
            "reading.tag-catalog",
            tagId.value.toString(),
            SyncOperationKind.Delete,
            existing.fields(),
        ) {
            delegate.deleteTagCatalogThreadHistorySynchronously(tagId)
        }
    }

    override suspend fun saveRssSearchReaderModeHistory(
        history: RssSearchReadingHistory,
    ) = withContext(storageDispatcher) {
        val syncId = delegate.getRssSubscriptionSyncId(history.subscriptionId)
        if (syncId == null) {
            delegate.saveRssSearchReaderModeHistory(history)
            return@withContext
        }
        val existing = delegate.getRssSearchReaderModeHistoryPosition(history.subscriptionId)
        record(
            "reading.rss-search",
            syncId,
            if (existing == null) SyncOperationKind.Put else SyncOperationKind.Patch,
            history.fields(syncId),
        ) {
            delegate.saveRssSearchReaderModeHistorySynchronously(history)
        }
    }

    override suspend fun deleteRssSearchHistory(subscriptionId: Long) = withContext(storageDispatcher) {
        val existing = delegate.getRssSearchReaderModeHistoryPosition(subscriptionId) ?: return@withContext
        val syncId = delegate.getRssSubscriptionSyncId(subscriptionId)
        if (syncId == null) {
            delegate.deleteRssSearchHistory(subscriptionId)
            return@withContext
        }
        record("reading.rss-search", syncId, SyncOperationKind.Delete, existing.fields(syncId)) {
            delegate.deleteRssSearchHistorySynchronously(subscriptionId)
        }
    }

    override suspend fun saveRssCatalogThreadHistory(
        history: RssCatalogReadingHistory,
    ) = withContext(storageDispatcher) {
        val syncId = delegate.getRssSubscriptionSyncId(history.subscriptionId)
        if (syncId == null) {
            delegate.saveRssCatalogThreadHistory(history)
            return@withContext
        }
        val existing = delegate.getRssCatalogThreadHistoryPosition(history.subscriptionId)
        recordSynchronous(
            "reading.rss-catalog",
            syncId,
            if (existing == null) SyncOperationKind.Put else SyncOperationKind.Patch,
            history.fields(syncId),
        ) {
            delegate.saveRssCatalogThreadHistorySynchronously(history)
        }
    }

    override suspend fun deleteRssCatalogThreadHistory(subscriptionId: Long) = withContext(storageDispatcher) {
        val existing = delegate.getRssCatalogThreadHistoryPosition(subscriptionId) ?: return@withContext
        val syncId = delegate.getRssSubscriptionSyncId(subscriptionId)
        if (syncId == null) {
            delegate.deleteRssCatalogThreadHistory(subscriptionId)
            return@withContext
        }
        record("reading.rss-catalog", syncId, SyncOperationKind.Delete, existing.fields(syncId)) {
            delegate.deleteRssCatalogThreadHistorySynchronously(subscriptionId)
        }
    }

    override suspend fun deleteImagePositionAt(
        tid: ThreadId, observedAt: Long,
        applyDelete: (ImageReadingHistory, () -> Unit) -> Unit,
    ): Boolean = withContext(storageDispatcher) {
        historyWriteMutex.withLock {
            delegate.deleteImagePositionAt(tid, observedAt) { image, delete ->
                applyDelete(image) {
                    val draft = draft("reading.image", image.postId.value.toString(), SyncOperationKind.Delete, image.fields())
                    recorder.recordAuthorizedDeleteBatch(listOf(draft), "reading-history:selected-combined") { delete() }
                }
            }
        }
    }

    override suspend fun deleteCombinedHistoryBatch(items: List<AnyReadingHistory>) = withContext(storageDispatcher) {
        historyWriteMutex.withLock {
            val drafts = threadDeleteDrafts(items.filterIsInstance<ThreadReadingHistory>()) + items.mapNotNull { item ->
                when (item) {
                    is ThreadReadingHistory -> null
                    is TagMangaReadingHistory ->
                        draft(
                            "reading.tag-manga",
                            item.tagId.value.toString(),
                            SyncOperationKind.Delete,
                            item.fields(),
                        )
                    is ImageReadingHistory ->
                        draft(
                            "reading.image",
                            item.postId.value.toString(),
                            SyncOperationKind.Delete,
                            item.fields(),
                        )
                    is TagCatalogReadingHistory ->
                        draft(
                            "reading.tag-catalog",
                            item.tagId.value.toString(),
                            SyncOperationKind.Delete,
                            item.fields(),
                        )
                    is RssSearchReadingHistory ->
                        delegate.getRssSubscriptionSyncId(item.subscriptionId)?.let { syncId ->
                            draft("reading.rss-search", syncId, SyncOperationKind.Delete, item.fields(syncId))
                        }
                    is RssCatalogReadingHistory ->
                        delegate.getRssSubscriptionSyncId(item.subscriptionId)?.let { syncId ->
                            draft("reading.rss-catalog", syncId, SyncOperationKind.Delete, item.fields(syncId))
                        }
                }
            }.distinctBy { "${it.domainId.value}|${it.entityId.value}" }
            recordAuthorizedDeleteBatch(drafts, "reading-history:selected-combined") {
                delegate.deleteCombinedHistoryBatchSynchronously(items)
            }
        }
    }

    override suspend fun deleteAllCombinedHistory() = withContext(storageDispatcher) {
        historyWriteMutex.withLock {
            val threads = delegate.allThreadHistoryForDeletion()
            val images = delegate.getAllImageHistoryForSync()
            val mangaTags = delegate.getAllTagMangaHistoryForSync()
            val tagCatalogs = delegate.getAllTagCatalogHistoryForSync()
            val rssSearch = delegate.getAllRssSearchHistoryForSync()
            val rssCatalog = delegate.getAllRssCatalogHistoryForSync()
            val drafts = threads.map {
                draft("reading.thread", threadEntityId(it), SyncOperationKind.Delete, it.fields())
            } + images.map {
                draft("reading.image", it.postId.value.toString(), SyncOperationKind.Delete, it.fields())
            } + mangaTags.map {
                draft(
                    "reading.tag-manga",
                    it.tagId.value.toString(),
                    SyncOperationKind.Delete,
                    it.fields(),
                )
            } + tagCatalogs.map {
                draft(
                    "reading.tag-catalog",
                    it.tagId.value.toString(),
                    SyncOperationKind.Delete,
                    it.fields(),
                )
            } + rssSearch.mapNotNull {
                delegate.getRssSubscriptionSyncId(it.subscriptionId)?.let { syncId ->
                    draft("reading.rss-search", syncId, SyncOperationKind.Delete, it.fields(syncId))
                }
            } + rssCatalog.mapNotNull {
                delegate.getRssSubscriptionSyncId(it.subscriptionId)?.let { syncId ->
                    draft("reading.rss-catalog", syncId, SyncOperationKind.Delete, it.fields(syncId))
                }
            }
            recordAuthorizedDeleteBatch(drafts, "reading-history:all-combined") {
                delegate.deleteAllCombinedHistorySynchronously()
            }
        }
    }

    override suspend fun recordReadingDuration(dateKey: String, durationMillis: Long) =
        withContext(storageDispatcher) {
        if (durationMillis <= 0) return@withContext
        val current = delegate.getReadingDurationTotal(dateKey, dateKey)
        val next = current + durationMillis
        record(
            "reading.time",
            dateKey,
            if (current == 0L) SyncOperationKind.Put else SyncOperationKind.Patch,
            mapOf(
                "dateKey" to dateKey,
                "durationMillis" to next.toString(),
                "updatedAt" to currentTimeMillis().toString(),
            ),
        ) {
            delegate.recordReadingDurationSynchronously(dateKey, durationMillis)
        }
    }

    private fun threadDeleteDraft(history: ThreadReadingHistory) =
        draft("reading.thread", threadEntityId(history), SyncOperationKind.Delete, history.fields())

    private fun threadDeleteDrafts(items: List<ThreadReadingHistory>) =
        items.distinctBy { Triple(it.threadId, it.threadType, it.authorId) }.flatMap {
            delegate.threadHistoryForDeletion(it.threadId, it.threadType, it.authorId)
        }.map(::threadDeleteDraft)

    private suspend fun record(
        domain: String,
        entityId: String,
        kind: SyncOperationKind,
        fields: Map<String, String?>,
        mutation: () -> Unit,
    ) = withContext(storageDispatcher) {
        recordSynchronous(domain, entityId, kind, fields, mutation)
    }

    private suspend fun recordAuthorizedDeleteBatch(
        drafts: List<LocalSyncOperationDraft>,
        scopeKey: String,
        mutation: () -> Unit,
    ): Unit = withContext(storageDispatcher) {
        if (drafts.isEmpty()) {
            mutation()
        } else {
            recorder.recordAuthorizedDeleteBatch(drafts, scopeKey) {
                mutation()
            }
        }
    }

    private fun recordSynchronous(
        domain: String,
        entityId: String,
        kind: SyncOperationKind,
        fields: Map<String, String?>,
        mutation: () -> Unit,
    ) {
        recorder.record(
            domain = domain,
            entityId = entityId,
            kind = kind,
            fields = fields,
            entityGeneration = recorder.currentGeneration(domain, entityId),
        ) {
            mutation()
        }
    }

    private fun draft(
        domain: String,
        entityId: String,
        kind: SyncOperationKind,
        fields: Map<String, String?>,
    ) = LocalSyncOperationDraft(
        domainId = SyncDomainId(domain),
        entityId = SyncEntityId(entityId),
        entityGeneration = recorder.currentGeneration(domain, entityId),
        kind = kind,
        fields = fields,
    )

    private fun threadEntityId(history: ThreadReadingHistory): String =
        "${history.threadId.value}|${history.threadType.name}|" +
            "${history.authorId?.value ?: 0}|${history.historyOrigin.name}"

    private fun ThreadReadingHistory.fields() = mapOf(
        "threadId" to threadId.value.toString(),
        "threadType" to threadType.name,
        "authorId" to (authorId?.value ?: 0).toString(),
        "historyOrigin" to historyOrigin.name,
        "threadName" to threadName,
        // Keep the field present with null so a later valid local mutation also clears any
        // previously synced non-portable cover instead of leaving stale remote data behind.
        "threadCover" to appSyncThreadCoverOrNull(threadCover),
        "lastUpdatedTime" to lastUpdatedTime?.toString(),
        "forumName" to forumName,
        "forumId" to forumId?.value?.toString(),
        "page" to page.toString(),
        "postId" to postId.value.toString(),
        "postTitle" to postTitle,
        "anchorPostId" to anchorPostId.toString(),
        "anchorPostRatio" to anchorPostRatio?.toString(),
        "anchorBlockId" to anchorBlockId,
        "anchorBlockType" to anchorBlockType,
        "anchorBlockRatio" to anchorBlockRatio?.toString(),
        "globalScrollY" to globalScrollY?.toString(),
        "viewportHeight" to viewportHeight?.toString(),
        "firstVisibleItemIndex" to firstVisibleItemIndex?.toString(),
        "firstVisibleItemOffset" to firstVisibleItemOffset?.toString(),
        "lastVisitTime" to lastVisitTime.toString(),
    ).withReaderAnchorFields(floorAuthor?.value, imageSource, imageOccurrence)

    private fun ImageReadingHistory.fields() = mapOf(
        "postId" to postId.value.toString(),
        "threadId" to threadId.value.toString(),
        "pageIndex" to pageIndex.toString(),
        "totalPages" to totalPages.toString(),
        "firstVisibleItemIndex" to firstVisibleItemIndex?.toString(),
        "firstVisibleItemOffset" to firstVisibleItemOffset?.toString(),
        "lastVisitTime" to lastVisitTime.toString(),
    ).withReaderAnchorFields(anchor?.floorPid?.value, anchor?.sourceId, anchor?.occurrence, anchor?.forumPage, anchor?.scopeAuthor?.value)

    private fun TagMangaReadingHistory.fields() = mapOf(
        "tagId" to tagId.value.toString(),
        "tagName" to tagName,
        "tagPage" to tagPage.toString(),
        "threadId" to threadId.value.toString(),
        "threadTitle" to threadTitle,
        "threadImagePageIndex" to threadImagePageIndex.toString(),
        "threadImageTotalPages" to threadImageTotalPages.toString(),
        "firstVisibleItemIndex" to firstVisibleItemIndex?.toString(),
        "firstVisibleItemOffset" to firstVisibleItemOffset?.toString(),
        "lastVisitTime" to lastVisitTime.toString(),
        "coverUrl" to coverUrl,
    )

    private fun TagCatalogReadingHistory.fields() = mapOf(
        "tagId" to tagId.value.toString(),
        "tagName" to tagName,
        "tagPage" to tagPage.toString(),
        "threadId" to threadId.value.toString(),
        "threadTitle" to threadTitle,
        "threadPage" to threadPage.toString(),
        "postId" to postId.value.toString(),
        "postTitle" to postTitle,
        "authorId" to authorId?.value?.toString(),
        "anchorPostId" to anchorPostId.toString(),
        "anchorPostRatio" to anchorPostRatio?.toString(),
        "anchorBlockId" to anchorBlockId,
        "anchorBlockType" to anchorBlockType,
        "anchorBlockRatio" to anchorBlockRatio?.toString(),
        "viewportHeight" to viewportHeight?.toString(),
        "firstVisibleItemIndex" to firstVisibleItemIndex?.toString(),
        "firstVisibleItemOffset" to firstVisibleItemOffset?.toString(),
        "lastVisitTime" to lastVisitTime.toString(),
        "coverUrl" to coverUrl,
    )

    private fun RssSearchReadingHistory.fields(syncId: String) = mapOf(
        "subscriptionSyncId" to syncId,
        "subscriptionTitle" to subscriptionTitle,
        "subscriptionQuery" to subscriptionQuery,
        "subscriptionPage" to subscriptionPage.toString(),
        "threadId" to threadId.value.toString(),
        "threadTitle" to threadTitle,
        "threadImagePageIndex" to threadImagePageIndex.toString(),
        "threadImageTotalPages" to threadImageTotalPages.toString(),
        "firstVisibleItemIndex" to firstVisibleItemIndex?.toString(),
        "firstVisibleItemOffset" to firstVisibleItemOffset?.toString(),
        "lastVisitTime" to lastVisitTime.toString(),
        "coverUrl" to coverUrl,
    )

    private fun RssCatalogReadingHistory.fields(syncId: String) = mapOf(
        "subscriptionSyncId" to syncId,
        "subscriptionTitle" to subscriptionTitle,
        "subscriptionQuery" to subscriptionQuery,
        "subscriptionPage" to subscriptionPage.toString(),
        "threadId" to threadId.value.toString(),
        "threadTitle" to threadTitle,
        "threadPage" to threadPage.toString(),
        "postId" to postId.value.toString(),
        "postTitle" to postTitle,
        "authorId" to authorId?.value?.toString(),
        "anchorPostId" to anchorPostId.toString(),
        "anchorPostRatio" to anchorPostRatio?.toString(),
        "anchorBlockId" to anchorBlockId,
        "anchorBlockType" to anchorBlockType,
        "anchorBlockRatio" to anchorBlockRatio?.toString(),
        "viewportHeight" to viewportHeight?.toString(),
        "firstVisibleItemIndex" to firstVisibleItemIndex?.toString(),
        "firstVisibleItemOffset" to firstVisibleItemOffset?.toString(),
        "lastVisitTime" to lastVisitTime.toString(),
        "coverUrl" to coverUrl,
    )
}

internal fun Map<String, String?>.withReaderAnchorFields(author: Number?, source: String?, occurrence: Number?): Map<String, String?> =
    if (author == null) this else this + mapOf("floorAuthor" to author.toString(),
        "imageSource" to source, "imageOccurrence" to occurrence?.toString())

internal fun Map<String, String?>.withReaderAnchorFields(floor: Number?, source: String?, occurrence: Number?, page: Number?, author: Number?): Map<String, String?> =
    if (floor == null || source == null || occurrence == null || page == null) this else this + mapOf(
        "floorPid" to floor.toString(), "sourceId" to source, "imageOccurrence" to occurrence.toString(),
        "forumPage" to page.toString(), "scopeAuthor" to author?.toString())
