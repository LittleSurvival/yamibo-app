package me.thenano.yamibo.yamibo_app.repository.readhistory

import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.ImageReadingHistory as ImageReadingHistoryRow
import me.thenano.yamibo.yamibo_app.MangaTagReadingHistory
import me.thenano.yamibo.yamibo_app.ReadingHistory
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.FavoriteStoreRepository.FavoriteTargetType
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.AnyReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.HistoryFilter
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.HistoryFilterCount
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ImageAnchor
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ImageReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.LastVisitLookup
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ReadingDurationDay
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.RssCatalogReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.RssSearchReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.TagCatalogReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.TagMangaReadingHistory
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadEntryType
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadHistoryOrigin
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadReadingHistory
import me.thenano.yamibo.yamibo_app.repository.rss.rssSearchSubscriptionSyncId
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis
import me.thenano.yamibo.yamibo_app.RssCatalogReadingHistory as RssCatalogReadingHistoryRow
import me.thenano.yamibo.yamibo_app.RssSearchReadingHistory as RssSearchReadingHistoryRow
import me.thenano.yamibo.yamibo_app.TagCatalogReadingHistory as TagCatalogReadingHistoryRow

/**
 * SQLDelight mutation entry points used inside the AppSync transaction.
 *
 * Public callers continue to use [ReadHistoryRepository]'s suspend API. These methods exist so
 * the operation recorder can keep the local row and its AppSync operation atomic without bridging
 * a suspend call with runBlocking.
 */
internal interface TransactionalReadHistoryRepository : ReadHistoryRepository {
    fun threadHistoryForDeletion(
        tid: ThreadId,
        type: ThreadEntryType,
        author: UserId?,
    ): List<ThreadReadingHistory>
    fun allThreadHistoryForDeletion(): List<ThreadReadingHistory>
    /** Returns the previous visit time, including when a stale write was ignored. */
    fun savePositionSynchronously(history: ThreadReadingHistory): Long?
    fun deleteHistorySynchronously(history: ThreadReadingHistory)
    fun deleteHistoryBatchSynchronously(items: List<ThreadReadingHistory>)
    fun deleteAllThreadHistorySynchronously()
    /** Returns the previous visit time from the same transaction as the position write. */
    fun saveImagePositionSynchronously(history: ImageReadingHistory): Long?
    fun saveTagMangaReaderModeHistorySynchronously(history: TagMangaReadingHistory)
    fun deleteMangaTagHistorySynchronously(tagId: TagId)

    fun saveTagCatalogThreadHistorySynchronously(history: TagCatalogReadingHistory)
    fun deleteTagCatalogThreadHistorySynchronously(tagId: TagId)

    fun saveRssSearchReaderModeHistorySynchronously(history: RssSearchReadingHistory)
    fun deleteRssSearchHistorySynchronously(subscriptionId: Long)

    fun saveRssCatalogThreadHistorySynchronously(history: RssCatalogReadingHistory)
    fun deleteRssCatalogThreadHistorySynchronously(subscriptionId: Long)
    fun deleteCombinedHistoryBatchSynchronously(items: List<AnyReadingHistory>)
    fun deleteAllCombinedHistorySynchronously()
    fun recordReadingDurationSynchronously(dateKey: String, durationMillis: Long)
}

internal class SqlDelightReadHistoryRepository(
    private val db: Database,
) : TransactionalReadHistoryRepository {
    private companion object {
        const val COMBINED_HISTORY_BATCH_SIZE = 500L
        const val MAX_HISTORY_ITEMS = 2000L
    }

    private val queries = db.readingHistoryQueries
    private val readingTimeQueries = db.readingTimeStatQueries

    override suspend fun savePosition(history: ThreadReadingHistory) {
        savePositionSynchronously(history)
    }

    override fun threadHistoryForDeletion(tid: ThreadId, type: ThreadEntryType, author: UserId?) =
        queries.getAllByThreadKey(tid.value.toLong(), type.name, author?.value?.toLong() ?: 0L)
            .executeAsList().map { it.toHistory() }

    override fun allThreadHistoryForDeletion() = queries.getAllForBackup().executeAsList().map { it.toHistory() }

    private fun lastVisitForOrigin(history: ThreadReadingHistory): Long? =
        queries.timeOfOrigin(history.threadId.value.toLong(), history.threadType.name,
            history.authorId?.value?.toLong() ?: 0L, history.historyOrigin.name).executeAsOneOrNull()

    override fun savePositionSynchronously(history: ThreadReadingHistory): Long? =
        db.transactionWithResult {
            val previous = lastVisitForOrigin(history)
            if (previous != null && previous > history.lastVisitTime) return@transactionWithResult previous
            queries.upsert(
                threadId = history.threadId.value.toLong(),
                threadType = history.threadType.name,
                threadName = history.threadName,
                threadCover = history.threadCover,
                forumName = history.forumName,
                forumId = history.forumId?.value?.toLong(),
                authorId = history.authorId?.value?.toLong() ?: 0L,
                page = history.page.toLong(),
                postId = history.postId.value.toLong(),
                postTitle = history.postTitle,
                anchorPostId = history.anchorPostId,
                anchorPostRatio = history.anchorPostRatio?.toDouble(),
                anchorBlockId = history.anchorBlockId,
                anchorBlockType = history.anchorBlockType,
                anchorBlockRatio = history.anchorBlockRatio?.toDouble(),
                globalScrollY = history.globalScrollY?.toLong(),
                viewportHeight = history.viewportHeight?.toLong(),
                firstVisibleItemIndex = history.firstVisibleItemIndex?.toLong(),
                firstVisibleItemOffset = history.firstVisibleItemOffset?.toLong(),
                historyOrigin = history.historyOrigin.name,
                lastVisitTime = history.lastVisitTime,
                lastUpdatedTime = history.lastUpdatedTime
            )
            if (history.floorAuthor != null || previous == history.lastVisitTime) {
                db.storeTextPositionDetail(history.threadId.value.toLong(), history.threadType.name,
                    history.authorId?.value?.toLong() ?: 0L, history.historyOrigin.name, history.lastVisitTime,
                    history.floorAuthor?.value?.toLong(), history.imageSource, history.imageOccurrence?.toLong())
            }
            queries.trimToLatest(MAX_HISTORY_ITEMS)
            previous
        }

    override suspend fun getLastVisitTimes(
        lookups: Collection<LastVisitLookup>,
        isMangaMode: Boolean,
    ): Map<Long, Long> {
        if (lookups.isEmpty()) return emptyMap()
        val threadLookups = lookups.filter {
            it.targetType == FavoriteTargetType.ThreadNormal ||
                it.targetType == FavoriteTargetType.ThreadNovel
        }
        val threadRows = threadLookups.map { it.targetId }.distinct().takeIf { it.isNotEmpty() }
            ?.let { queries.getByThreadIds(it).executeAsList() }
            .orEmpty()
            .associateBy {
                Triple(
                    it.threadId,
                    threadEntryTypeFromStorage(it.threadType),
                    it.authorId,
                )
            }
        val tagLookups = lookups.filter {
            it.targetType == FavoriteTargetType.TagManga
        }
        val tagIds = tagLookups.map { it.targetId }.distinct()
        val tagTimes = if (tagIds.isEmpty()) {
            emptyMap()
        } else if (isMangaMode) {
            mangaTagQueries.getByTagIds(tagIds).executeAsList().associate { it.tagId to it.lastVisitTime }
        } else {
            tagCatalogQueries.getByTagIds(tagIds).executeAsList().associate { it.tagId to it.lastVisitTime }
        }
        val rssLookups = lookups.filter {
            it.targetType == FavoriteTargetType.RssSearch
        }
        val rssIds = rssLookups.map { it.targetId }.distinct()
        val rssTimes = if (rssIds.isEmpty()) {
            emptyMap()
        } else if (isMangaMode) {
            rssSearchQueries.getBySubscriptionIds(rssIds).executeAsList()
                .associate { it.subscriptionId to it.lastVisitTime }
        } else {
            rssCatalogQueries.getBySubscriptionIds(rssIds).executeAsList()
                .associate { it.subscriptionId to it.lastVisitTime }
        }
        return lookups.associate { lookup ->
            val value = when (lookup.targetType) {
                FavoriteTargetType.ThreadNormal ->
                    threadRows[Triple(lookup.targetId, ThreadEntryType.Normal, 0L)]?.lastVisitTime
                FavoriteTargetType.ThreadNovel ->
                    threadRows[Triple(
                        lookup.targetId,
                        ThreadEntryType.Novel,
                        lookup.authorId?.value?.toLong() ?: 0L,
                    )]?.lastVisitTime
                FavoriteTargetType.TagManga -> tagTimes[lookup.targetId]
                FavoriteTargetType.RssSearch -> rssTimes[lookup.targetId]
            }
            lookup.itemId to (value ?: 0L)
        }
    }


    override suspend fun getPosition(
        tid: ThreadId,
        threadType: ThreadEntryType,
        authorId: UserId?
    ): ThreadReadingHistory? {
        return queries.getByThreadKey(
            threadId = tid.value.toLong(),
            threadType = threadType.name,
            authorId = authorId?.value?.toLong() ?: 0L
        ).executeAsOneOrNull()?.toAnchoredHistory()
    }

    override suspend fun getLatestTextPosition(tid: ThreadId) =
        queries.latestDirectInThread(tid.value.toLong()).executeAsOneOrNull()?.toAnchoredHistory()

    private fun ReadingHistory.toAnchoredHistory(): ThreadReadingHistory {
        val basic = toHistory()
        val anchor = queries.getTextAnchor(threadId, threadType, authorId, historyOrigin, lastVisitTime)
            .executeAsOneOrNull() ?: return basic
        return basic.copy(floorAuthor = UserId(anchor.floorAuthor.toInt()), imageSource = anchor.imageSource,
            imageOccurrence = anchor.occurrence?.toInt())
    }

    override suspend fun getHistoryPage(
        page: Int,
        pageSize: Int
    ): List<ThreadReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        return queries.getPage(pageSize.toLong(), offset.toLong())
            .executeAsList()
            .map { it.toHistory() }
    }

    override suspend fun getHistoryCount(): Long {
        return queries.countAll().executeAsOne()
    }

    override suspend fun deleteHistory(
        tid: ThreadId,
        threadType: ThreadEntryType,
        authorId: UserId?
    ) {
        getPosition(tid, threadType, authorId)?.let(::deleteHistorySynchronously)
    }

    override fun deleteHistorySynchronously(history: ThreadReadingHistory) {
        queries.deleteByThreadKey(
            threadId = history.threadId.value.toLong(),
            threadType = history.threadType.name,
            authorId = history.authorId?.value?.toLong() ?: 0L
        )
    }

    override suspend fun deleteAll() {
        deleteAllThreadHistorySynchronously()
    }

    override fun deleteAllThreadHistorySynchronously() {
        queries.deleteAll()
    }

    override suspend fun searchHistory(
        query: String,
        page: Int,
        pageSize: Int
    ): List<ThreadReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        return queries.searchByName(query, pageSize.toLong(), offset.toLong())
            .executeAsList()
            .map { it.toHistory() }
    }

    override suspend fun searchHistoryCount(query: String): Long {
        return queries.countByName(query).executeAsOne()
    }

    override suspend fun deleteHistoryBatch(items: List<ThreadReadingHistory>) {
        deleteHistoryBatchSynchronously(items)
    }

    override fun deleteHistoryBatchSynchronously(items: List<ThreadReadingHistory>) {
        if (items.isEmpty()) return
        db.transaction {
            items.forEach { item ->
                queries.deleteByThreadKey(
                    threadId = item.threadId.value.toLong(),
                    threadType = item.threadType.name,
                    authorId = item.authorId?.value?.toLong() ?: 0L
                )
            }
        }
    }

    private fun threadEntryTypeFromStorage(value: String?): ThreadEntryType =
        ThreadEntryType.entries.firstOrNull { it.name == value } ?: ThreadEntryType.Normal

    private fun ReadingHistory.toHistory(): ThreadReadingHistory {
        return ThreadReadingHistory(
            threadType = threadEntryTypeFromStorage(threadType),
            threadName = threadName,
            threadId = ThreadId(threadId.toInt()),
            threadCover = threadCover,
            lastUpdatedTime = lastUpdatedTime,
            forumName = forumName,
            forumId = forumId?.toInt()?.let { ForumId(it) },
            authorId = authorId.takeIf { it != 0L }?.toInt()?.let { UserId(it) },
            page = page.toInt(),
            postId = PostId(postId.toInt()),
            postTitle = postTitle,
            anchorPostId = anchorPostId,
            anchorPostRatio = anchorPostRatio?.toFloat(),
            anchorBlockId = anchorBlockId,
            anchorBlockType = anchorBlockType,
            anchorBlockRatio = anchorBlockRatio?.toFloat(),
            globalScrollY = globalScrollY?.toInt(),
            viewportHeight = viewportHeight?.toInt(),
            firstVisibleItemIndex = firstVisibleItemIndex?.toInt(),
            firstVisibleItemOffset = firstVisibleItemOffset?.toInt(),
            historyOrigin = ThreadHistoryOrigin.entries.firstOrNull { it.name == historyOrigin } ?: ThreadHistoryOrigin.Direct,
            lastVisitTime = lastVisitTime
        )
    }

    private val imageQueries = db.imageReadingHistoryQueries

    override suspend fun saveImagePosition(history: ImageReadingHistory) {
        saveImagePositionSynchronously(history)
    }

    override fun saveImagePositionSynchronously(history: ImageReadingHistory): Long? =
        db.transactionWithResult {
            val observed = imageQueries.getByPostId(history.postId.value.toLong()).executeAsOneOrNull()?.lastVisitTime
            if (observed != null && observed > history.lastVisitTime) return@transactionWithResult observed
            imageQueries.upsert(
                postId = history.postId.value.toLong(),
                threadId = history.threadId.value.toLong(),
                pageIndex = history.pageIndex.toLong(),
                totalPages = history.totalPages.toLong(),
                firstVisibleItemIndex = history.firstVisibleItemIndex?.toLong(),
                firstVisibleItemOffset = history.firstVisibleItemOffset?.toLong(),
                lastVisitTime = history.lastVisitTime
            )
            val anchor = history.anchor
            if (anchor != null || observed == history.lastVisitTime) {
                db.storeImagePositionDetail(history.postId.value.toLong(), history.lastVisitTime,
                    anchor?.floorPid?.value?.toLong(), anchor?.sourceId, anchor?.occurrence?.toLong(), anchor?.forumPage?.toLong(),
                    anchor?.scopeAuthor?.value?.toLong())
            }
            imageQueries.trimToLatest(MAX_HISTORY_ITEMS)
            observed
        }

    override suspend fun getImagePosition(postId: PostId): ImageReadingHistory? {
        return imageQueries.getByPostId(postId.value.toLong()).executeAsOneOrNull()?.toReaderPosition()
    }

    override suspend fun getLatestImagePosition(tid: ThreadId) =
        imageQueries.latestInThread(tid.value.toLong()).executeAsOneOrNull()?.toReaderPosition()

    override suspend fun getImagePositionAt(tid: ThreadId, observedAt: Long) =
        imageQueries.atObservation(tid.value.toLong(), observedAt).executeAsOneOrNull()?.toReaderPosition()

    override suspend fun deleteImagePositionAt(
        tid: ThreadId, observedAt: Long, applyDelete: (ImageReadingHistory, () -> Unit) -> Unit,
    ): Boolean = db.transactionWithResult {
        val image = imageQueries.atObservation(tid.value.toLong(), observedAt).executeAsOneOrNull()
            ?: return@transactionWithResult false
        var deleted = false
        applyDelete(image.toReaderPosition()) {
            check(imageQueries.deleteAtObservation(image.postId, image.threadId, observedAt).value == 1L)
            deleted = true
        }
        deleted
    }

    private fun ImageReadingHistoryRow.toReaderPosition(): ImageReadingHistory {
        val anchor = imageQueries.getAnchor(postId, lastVisitTime).executeAsOneOrNull()
        return ImageReadingHistory(
            postId = PostId(postId.toInt()), threadId = ThreadId(threadId.toInt()),
            pageIndex = pageIndex.toInt(), totalPages = totalPages.toInt(),
            firstVisibleItemIndex = firstVisibleItemIndex?.toInt(), firstVisibleItemOffset = firstVisibleItemOffset?.toInt(),
            lastVisitTime = lastVisitTime, anchor = anchor?.let {
                ImageAnchor(PostId(it.floorPid.toInt()), it.sourceId, it.occurrence.toInt(),
                    it.page.toInt(), it.authorId?.let { uid -> UserId(uid.toInt()) })
            },
        )
    }

    private val mangaTagQueries = db.mangaTagReadingHistoryQueries
    private val tagCatalogQueries = db.tagCatalogReadingHistoryQueries

    override suspend fun saveTagMangaReaderModeHistory(history: TagMangaReadingHistory) {
        saveTagMangaReaderModeHistorySynchronously(history)
    }

    override fun saveTagMangaReaderModeHistorySynchronously(
        history: TagMangaReadingHistory,
    ) {
        mangaTagQueries.upsert(
            tagId = history.tagId.value.toLong(),
            tagName = history.tagName,
            tagPage = history.tagPage.toLong(),
            threadId = history.threadId.value.toLong(),
            threadTitle = history.threadTitle,
            threadImagePageIndex = history.threadImagePageIndex.toLong(),
            threadImageTotalPages = history.threadImageTotalPages.toLong(),
            firstVisibleItemIndex = history.firstVisibleItemIndex?.toLong(),
            firstVisibleItemOffset = history.firstVisibleItemOffset?.toLong(),
            lastVisitTime = history.lastVisitTime,
            coverUrl = history.coverUrl
        )
        mangaTagQueries.trimToLatest(MAX_HISTORY_ITEMS)
    }

    override suspend fun getTagMangaReaderModeHistoryPosition(tagId: TagId): TagMangaReadingHistory? {
        val history = mangaTagQueries.getByTagId(tagId.value.toLong()).executeAsOneOrNull()
        return history?.let {
            TagMangaReadingHistory(
                tagId = TagId(it.tagId.toInt()),
                tagName = it.tagName,
                tagPage = it.tagPage.toInt(),
                threadId = ThreadId(it.threadId.toInt()),
                threadTitle = it.threadTitle,
                threadImagePageIndex = it.threadImagePageIndex.toInt(),
                threadImageTotalPages = it.threadImageTotalPages.toInt(),
                firstVisibleItemIndex = it.firstVisibleItemIndex?.toInt(),
                firstVisibleItemOffset = it.firstVisibleItemOffset?.toInt(),
                lastVisitTime = it.lastVisitTime,
                coverUrl = it.coverUrl
            )
        }
    }

    override suspend fun deleteMangaTagHistory(tagId: TagId) {
        deleteMangaTagHistorySynchronously(tagId)
    }

    override fun deleteMangaTagHistorySynchronously(tagId: TagId) {
        mangaTagQueries.deleteByTagId(tagId.value.toLong())
    }

    override suspend fun saveTagCatalogThreadHistory(history: TagCatalogReadingHistory) {
        saveTagCatalogThreadHistorySynchronously(history)
    }

    override fun saveTagCatalogThreadHistorySynchronously(
        history: TagCatalogReadingHistory,
    ) {
        db.transaction {
            // A late retry from a disposed reader must not replace a newer catalog visit.
            val current = tagCatalogQueries.getByTagId(history.tagId.value.toLong()).executeAsOneOrNull()
            if (current != null && current.lastVisitTime > history.lastVisitTime) return@transaction
            tagCatalogQueries.upsert(
                tagId = history.tagId.value.toLong(),
                tagName = history.tagName,
                tagPage = history.tagPage.toLong(),
                threadId = history.threadId.value.toLong(),
                threadTitle = history.threadTitle,
                threadPage = history.threadPage.toLong(),
                postId = history.postId.value.toLong(),
                postTitle = history.postTitle,
                authorId = history.authorId?.value?.toLong(),
                anchorPostId = history.anchorPostId,
                anchorPostRatio = history.anchorPostRatio?.toDouble(),
                anchorBlockId = history.anchorBlockId,
                anchorBlockType = history.anchorBlockType,
                anchorBlockRatio = history.anchorBlockRatio?.toDouble(),
                viewportHeight = history.viewportHeight?.toLong(),
                firstVisibleItemIndex = history.firstVisibleItemIndex?.toLong(),
                firstVisibleItemOffset = history.firstVisibleItemOffset?.toLong(),
                lastVisitTime = history.lastVisitTime,
                coverUrl = history.coverUrl,
            )
            tagCatalogQueries.trimToLatest(MAX_HISTORY_ITEMS)
        }
    }

    override suspend fun getTagCatalogThreadHistoryPosition(tagId: TagId): TagCatalogReadingHistory? {
        return tagCatalogQueries.getByTagId(tagId.value.toLong()).executeAsOneOrNull()?.toHistory()
    }

    override suspend fun deleteTagCatalogThreadHistory(tagId: TagId) {
        deleteTagCatalogThreadHistorySynchronously(tagId)
    }

    override fun deleteTagCatalogThreadHistorySynchronously(tagId: TagId) {
        tagCatalogQueries.getByTagId(tagId.value.toLong()).executeAsOneOrNull()?.let { history ->
            queries.deleteByThreadOrigin(
                threadId = history.threadId,
                threadType = ThreadEntryType.Normal.name,
                authorId = history.authorId ?: 0L,
                historyOrigin = ThreadHistoryOrigin.TagCatalog.name,
            )
        }
        tagCatalogQueries.deleteByTagId(tagId.value.toLong())
    }

    private val rssSearchQueries = db.rssSearchReadingHistoryQueries
    private val rssCatalogQueries = db.rssCatalogReadingHistoryQueries

    override suspend fun saveRssSearchReaderModeHistory(history: RssSearchReadingHistory) {
        saveRssSearchReaderModeHistorySynchronously(history)
    }

    override fun saveRssSearchReaderModeHistorySynchronously(
        history: RssSearchReadingHistory,
    ) {
        rssSearchQueries.upsert(
            subscriptionId = history.subscriptionId,
            subscriptionTitle = history.subscriptionTitle,
            subscriptionQuery = history.subscriptionQuery,
            subscriptionPage = history.subscriptionPage.toLong(),
            threadId = history.threadId.value.toLong(),
            threadTitle = history.threadTitle,
            threadImagePageIndex = history.threadImagePageIndex.toLong(),
            threadImageTotalPages = history.threadImageTotalPages.toLong(),
            firstVisibleItemIndex = history.firstVisibleItemIndex?.toLong(),
            firstVisibleItemOffset = history.firstVisibleItemOffset?.toLong(),
            lastVisitTime = history.lastVisitTime,
            coverUrl = history.coverUrl,
        )
        rssSearchQueries.trimToLatest(MAX_HISTORY_ITEMS)
    }

    override suspend fun getRssSearchReaderModeHistoryPosition(subscriptionId: Long): RssSearchReadingHistory? {
        return rssSearchQueries.getBySubscriptionId(subscriptionId).executeAsOneOrNull()?.toHistory()
    }

    override suspend fun deleteRssSearchHistory(subscriptionId: Long) {
        deleteRssSearchHistorySynchronously(subscriptionId)
    }

    override fun deleteRssSearchHistorySynchronously(subscriptionId: Long) {
        rssSearchQueries.deleteBySubscriptionId(subscriptionId)
    }

    override suspend fun saveRssCatalogThreadHistory(history: RssCatalogReadingHistory) {
        saveRssCatalogThreadHistorySynchronously(history)
    }

    override fun saveRssCatalogThreadHistorySynchronously(
        history: RssCatalogReadingHistory,
    ) {
        db.transaction {
            // A late retry from a disposed reader must not replace a newer catalog visit.
            val current = rssCatalogQueries.getBySubscriptionId(history.subscriptionId).executeAsOneOrNull()
            if (current != null && current.lastVisitTime > history.lastVisitTime) return@transaction
            rssCatalogQueries.upsert(
                subscriptionId = history.subscriptionId,
                subscriptionTitle = history.subscriptionTitle,
                subscriptionQuery = history.subscriptionQuery,
                subscriptionPage = history.subscriptionPage.toLong(),
                threadId = history.threadId.value.toLong(),
                threadTitle = history.threadTitle,
                threadPage = history.threadPage.toLong(),
                postId = history.postId.value.toLong(),
                postTitle = history.postTitle,
                authorId = history.authorId?.value?.toLong(),
                anchorPostId = history.anchorPostId,
                anchorPostRatio = history.anchorPostRatio?.toDouble(),
                anchorBlockId = history.anchorBlockId,
                anchorBlockType = history.anchorBlockType,
                anchorBlockRatio = history.anchorBlockRatio?.toDouble(),
                viewportHeight = history.viewportHeight?.toLong(),
                firstVisibleItemIndex = history.firstVisibleItemIndex?.toLong(),
                firstVisibleItemOffset = history.firstVisibleItemOffset?.toLong(),
                lastVisitTime = history.lastVisitTime,
                coverUrl = history.coverUrl,
            )
            rssCatalogQueries.trimToLatest(MAX_HISTORY_ITEMS)
        }
    }

    override suspend fun getRssCatalogThreadHistoryPosition(subscriptionId: Long): RssCatalogReadingHistory? {
        return rssCatalogQueries.getBySubscriptionId(subscriptionId).executeAsOneOrNull()?.toHistory()
    }

    override suspend fun deleteRssCatalogThreadHistory(subscriptionId: Long) {
        deleteRssCatalogThreadHistorySynchronously(subscriptionId)
    }

    override fun deleteRssCatalogThreadHistorySynchronously(subscriptionId: Long) {
        rssCatalogQueries.getBySubscriptionId(subscriptionId).executeAsOneOrNull()?.let { history ->
            queries.deleteByThreadOrigin(
                threadId = history.threadId,
                threadType = ThreadEntryType.Normal.name,
                authorId = history.authorId ?: 0L,
                historyOrigin = ThreadHistoryOrigin.RssCatalog.name,
            )
        }
        rssCatalogQueries.deleteBySubscriptionId(subscriptionId)
    }

    private fun RssSearchReadingHistoryRow.toHistory(): RssSearchReadingHistory {
        return RssSearchReadingHistory(
            subscriptionId = subscriptionId,
            subscriptionTitle = subscriptionTitle,
            subscriptionQuery = subscriptionQuery,
            subscriptionPage = subscriptionPage.toInt(),
            threadId = ThreadId(threadId.toInt()),
            threadTitle = threadTitle,
            threadImagePageIndex = threadImagePageIndex.toInt(),
            threadImageTotalPages = threadImageTotalPages.toInt(),
            firstVisibleItemIndex = firstVisibleItemIndex?.toInt(),
            firstVisibleItemOffset = firstVisibleItemOffset?.toInt(),
            lastVisitTime = lastVisitTime,
            coverUrl = coverUrl,
        )
    }

    private fun RssCatalogReadingHistoryRow.toHistory(): RssCatalogReadingHistory {
        return RssCatalogReadingHistory(
            subscriptionId = subscriptionId,
            subscriptionTitle = subscriptionTitle,
            subscriptionQuery = subscriptionQuery,
            subscriptionPage = subscriptionPage.toInt(),
            threadId = ThreadId(threadId.toInt()),
            threadTitle = threadTitle,
            threadPage = threadPage.toInt(),
            postId = PostId(postId.toInt()),
            postTitle = postTitle,
            authorId = authorId?.toInt()?.let { UserId(it) },
            anchorPostId = anchorPostId.takeIf { it != 0L } ?: postId,
            anchorPostRatio = anchorPostRatio?.toFloat(),
            anchorBlockId = anchorBlockId,
            anchorBlockType = anchorBlockType,
            anchorBlockRatio = anchorBlockRatio?.toFloat(),
            viewportHeight = viewportHeight?.toInt(),
            firstVisibleItemIndex = firstVisibleItemIndex?.toInt(),
            firstVisibleItemOffset = firstVisibleItemOffset?.toInt(),
            lastVisitTime = lastVisitTime,
            coverUrl = coverUrl,
        )
    }

    private fun MangaTagReadingHistory.toHistory(): TagMangaReadingHistory {
        return TagMangaReadingHistory(
            tagId = TagId(tagId.toInt()),
            tagName = tagName,
            tagPage = tagPage.toInt(),
            threadId = ThreadId(threadId.toInt()),
            threadTitle = threadTitle,
            threadImagePageIndex = threadImagePageIndex.toInt(),
            threadImageTotalPages = threadImageTotalPages.toInt(),
            firstVisibleItemIndex = firstVisibleItemIndex?.toInt(),
            firstVisibleItemOffset = firstVisibleItemOffset?.toInt(),
            lastVisitTime = lastVisitTime,
            coverUrl = coverUrl
        )
    }

    private fun TagCatalogReadingHistoryRow.toHistory(): TagCatalogReadingHistory {
        return TagCatalogReadingHistory(
            tagId = TagId(tagId.toInt()),
            tagName = tagName,
            tagPage = tagPage.toInt(),
            threadId = ThreadId(threadId.toInt()),
            threadTitle = threadTitle,
            threadPage = threadPage.toInt(),
            postId = PostId(postId.toInt()),
            postTitle = postTitle,
            authorId = authorId?.toInt()?.let { UserId(it) },
            anchorPostId = anchorPostId.takeIf { it != 0L } ?: postId,
            anchorPostRatio = anchorPostRatio?.toFloat(),
            anchorBlockId = anchorBlockId,
            anchorBlockType = anchorBlockType,
            anchorBlockRatio = anchorBlockRatio?.toFloat(),
            viewportHeight = viewportHeight?.toInt(),
            firstVisibleItemIndex = firstVisibleItemIndex?.toInt(),
            firstVisibleItemOffset = firstVisibleItemOffset?.toInt(),
            lastVisitTime = lastVisitTime,
            coverUrl = coverUrl,
        )
    }

    override suspend fun getCombinedHistoryPage(
        page: Int,
        pageSize: Int
    ): List<AnyReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        val windowSize = offset + pageSize
        val threads = loadThreadHistoryWindow(limit = windowSize)
        val tags = loadLatestTagCatalogHistoryWindow(limit = windowSize)
        val rss = loadLatestRssCatalogHistoryWindow(limit = windowSize)
        return buildList {
            addAll(threads)
            addAll(tags)
            addAll(rss)
        }
            .sortedByDescending { it.lastVisitTime }
            .drop(offset)
            .take(pageSize)
    }

    override suspend fun getCombinedHistoryCount(): Long {
        return queries.countAll().executeAsOne() +
            queries.countLatestTags().executeAsOne() +
            queries.countLatestRss().executeAsOne()
    }

    override suspend fun getCombinedHistoryPageByFilter(
        filter: HistoryFilter,
        page: Int,
        pageSize: Int
    ): List<AnyReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        return when (filter) {
            HistoryFilter.All -> getCombinedHistoryPage(page, pageSize)
            is HistoryFilter.Forum -> queries.getPageByForumId(
                filter.forumId.value.toLong(),
                pageSize.toLong(),
                offset.toLong(),
            ).executeAsList().map { it.toHistory() }
            HistoryFilter.Tag -> loadLatestTagCatalogHistoryWindow(limit = offset + pageSize)
                .drop(offset)
                .take(pageSize)
            HistoryFilter.Rss -> loadLatestRssCatalogHistoryWindow(limit = offset + pageSize)
                .drop(offset)
                .take(pageSize)
        }
    }

    override suspend fun getCombinedHistoryCountByFilter(filter: HistoryFilter): Long {
        return when (filter) {
            HistoryFilter.All -> getCombinedHistoryCount()
            is HistoryFilter.Forum -> queries.countByForumId(filter.forumId.value.toLong()).executeAsOne()
            HistoryFilter.Tag -> queries.countLatestTags().executeAsOne()
            HistoryFilter.Rss -> queries.countLatestRss().executeAsOne()
        }
    }

    override suspend fun getCombinedHistoryPageByFilters(
        filters: Set<HistoryFilter>,
        page: Int,
        pageSize: Int,
    ): List<AnyReadingHistory> {
        val normalized = filters.filterNot { it == HistoryFilter.All }.toSet()
        if (normalized.isEmpty()) return getCombinedHistoryPage(page, pageSize)
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        val perFilterLimit = offset + pageSize
        val items = mutableListOf<AnyReadingHistory>()
        for (filter in normalized) {
            items += getCombinedHistoryPageByFilter(filter, page = 1, pageSize = perFilterLimit)
        }
        return items
            .sortedByDescending { it.lastVisitTime }
            .drop(offset)
            .take(pageSize)
    }

    override suspend fun getCombinedHistoryCountByFilters(filters: Set<HistoryFilter>): Long {
        val normalized = filters.filterNot { it == HistoryFilter.All }.toSet()
        if (normalized.isEmpty()) return getCombinedHistoryCount()
        var total = 0L
        for (filter in normalized) {
            total += getCombinedHistoryCountByFilter(filter)
        }
        return total
    }

    override suspend fun getCombinedHistoryFilterCounts(): List<HistoryFilterCount> {
        val forumCounts = queries.getForumCounts().executeAsList().map { row ->
            val forumId = row.forumId
            HistoryFilterCount(
                filter = HistoryFilter.Forum(ForumId(forumId.toInt())),
                label = row.forumName?.takeIf { it.isNotBlank() } ?: "Forum $forumId",
                count = row.count,
            )
        }
        val tagCount = queries.countLatestTags().executeAsOne()
        val rssCount = queries.countLatestRss().executeAsOne()
        return buildList {
            add(
                HistoryFilterCount(
                    filter = HistoryFilter.All,
                    label = i18n("全部"),
                    count = getCombinedHistoryCount(),
                )
            )
            addAll(forumCounts)
            if (tagCount > 0L) {
                add(
                    HistoryFilterCount(
                        filter = HistoryFilter.Tag,
                        label = "Tag",
                        count = tagCount,
                    )
                )
            }
            if (rssCount > 0L) {
                add(
                    HistoryFilterCount(
                        filter = HistoryFilter.Rss,
                        label = "RSS",
                        count = rssCount,
                    )
                )
            }
        }
    }

    override suspend fun searchCombinedHistory(
        query: String,
        page: Int,
        pageSize: Int
    ): List<AnyReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        val windowSize = offset + pageSize
        val threads = loadThreadHistoryWindow(query, windowSize)
        val tags = loadLatestTagCatalogHistoryWindow(query, windowSize)
        val rss = loadLatestRssCatalogHistoryWindow(query, windowSize)
        return buildList {
            addAll(threads)
            addAll(tags)
            addAll(rss)
        }
            .sortedByDescending { it.lastVisitTime }
            .drop(offset)
            .take(pageSize)
    }

    override suspend fun searchCombinedHistoryCount(query: String): Long {
        return queries.countByName(query).executeAsOne() +
            queries.countLatestTagsByName(query).executeAsOne() +
            queries.countLatestRssByName(query).executeAsOne()
    }

    override suspend fun deleteCombinedHistoryBatch(items: List<AnyReadingHistory>) {
        deleteCombinedHistoryBatchSynchronously(items)
    }

    override fun deleteCombinedHistoryBatchSynchronously(items: List<AnyReadingHistory>) {
        val mangaTagIds = items.filterIsInstance<TagMangaReadingHistory>()
            .map { it.tagId.value.toLong() }.distinct()
        val tagCatalogIds = items.filterIsInstance<TagCatalogReadingHistory>()
            .map { it.tagId.value.toLong() }.distinct()
        val rssSearchIds = items.filterIsInstance<RssSearchReadingHistory>()
            .map { it.subscriptionId }.distinct()
        val rssCatalogIds = items.filterIsInstance<RssCatalogReadingHistory>()
            .map { it.subscriptionId }.distinct()

        items.filterIsInstance<ThreadReadingHistory>().forEach { item ->
            queries.deleteByThreadKey(
                threadId = item.threadId.value.toLong(),
                threadType = item.threadType.name,
                authorId = item.authorId?.value?.toLong() ?: 0L
            )
        }
        items.filterIsInstance<ImageReadingHistory>().forEach {
            imageQueries.deleteByPostId(it.postId.value.toLong())
        }
        if (mangaTagIds.isNotEmpty()) mangaTagQueries.deleteByTagIds(mangaTagIds)
        if (tagCatalogIds.isNotEmpty()) tagCatalogQueries.deleteByTagIds(tagCatalogIds)
        if (rssSearchIds.isNotEmpty()) rssSearchQueries.deleteBySubscriptionIds(rssSearchIds)
        if (rssCatalogIds.isNotEmpty()) rssCatalogQueries.deleteBySubscriptionIds(rssCatalogIds)
    }

    override suspend fun deleteAllCombinedHistory() {
        deleteAllCombinedHistorySynchronously()
    }

    override fun deleteAllCombinedHistorySynchronously() {
        queries.deleteAll()
        imageQueries.deleteAll()
        mangaTagQueries.deleteAll()
        tagCatalogQueries.deleteAll()
        rssSearchQueries.deleteAll()
        rssCatalogQueries.deleteAll()
    }

    override suspend fun getAllImageHistoryForSync() = imageQueries.getAll().executeAsList().map {
        ImageReadingHistory(
            postId = PostId(it.postId.toInt()),
            threadId = ThreadId(it.threadId.toInt()),
            pageIndex = it.pageIndex.toInt(),
            totalPages = it.totalPages.toInt(),
            firstVisibleItemIndex = it.firstVisibleItemIndex?.toInt(),
            firstVisibleItemOffset = it.firstVisibleItemOffset?.toInt(),
            lastVisitTime = it.lastVisitTime,
        )
    }

    override suspend fun getAllTagMangaHistoryForSync() =
        mangaTagQueries.getAll().executeAsList().map { it.toHistory() }

    override suspend fun getAllTagCatalogHistoryForSync() =
        tagCatalogQueries.getAll().executeAsList().map { it.toHistory() }

    override suspend fun getAllRssSearchHistoryForSync() =
        rssSearchQueries.getAll().executeAsList().map { it.toHistory() }

    override suspend fun getAllRssCatalogHistoryForSync() =
        rssCatalogQueries.getAll().executeAsList().map { it.toHistory() }

    override suspend fun getRssSubscriptionSyncId(subscriptionId: Long): String? =
        db.rssSearchSubscriptionQueries.getById(subscriptionId).executeAsOneOrNull()?.let {
            rssSearchSubscriptionSyncId(it.query, it.forumId)
        }

    override suspend fun recordReadingDuration(dateKey: String, durationMillis: Long) {
        recordReadingDurationSynchronously(dateKey, durationMillis)
    }

    override fun recordReadingDurationSynchronously(dateKey: String, durationMillis: Long) {
        if (durationMillis <= 0L) return
        readingTimeQueries.addDuration(dateKey, durationMillis, currentTimeMillis())
    }

    override suspend fun getReadingDurationDays(
        startDateKey: String,
        endDateKey: String,
    ): List<ReadingDurationDay> {
        return readingTimeQueries.getRange(startDateKey, endDateKey)
            .executeAsList()
            .map {
                ReadingDurationDay(
                    dateKey = it.dateKey,
                    durationMillis = it.durationMillis,
                )
            }
    }

    override suspend fun getReadingDurationTotal(startDateKey: String, endDateKey: String): Long {
        return readingTimeQueries.getTotalDuration(startDateKey, endDateKey).executeAsOne()
    }

    private fun loadThreadHistoryWindow(
        query: String? = null,
        limit: Int,
    ): List<ThreadReadingHistory> {
        if (limit <= 0) return emptyList()
        val rows = if (query.isNullOrBlank()) {
            queries.getPage(limit.toLong(), 0L).executeAsList()
        } else {
            queries.searchByName(query, limit.toLong(), 0L).executeAsList()
        }
        return rows.map { it.toHistory() }
    }

    private fun loadLatestTagCatalogHistoryWindow(
        query: String? = null,
        limit: Int,
    ): List<AnyReadingHistory> {
        if (limit <= 0) return emptyList()
        var sqlLimit = limit.toLong()
        while (true) {
            val mangaRows = if (query.isNullOrBlank()) {
                mangaTagQueries.getPage(sqlLimit, 0L).executeAsList()
            } else {
                mangaTagQueries.searchByName(query, query, sqlLimit, 0L).executeAsList()
            }
            val catalogRows = if (query.isNullOrBlank()) {
                tagCatalogQueries.getPage(sqlLimit, 0L).executeAsList()
            } else {
                tagCatalogQueries.searchByName(query, query, sqlLimit, 0L).executeAsList()
            }
            val merged = (mangaRows.map { it.toHistory() } + catalogRows.map { it.toHistory() })
                .latestByCatalogKey()
            if (merged.size >= limit ||
                (mangaRows.size.toLong() < sqlLimit && catalogRows.size.toLong() < sqlLimit) ||
                sqlLimit >= MAX_HISTORY_ITEMS
            ) {
                return merged.take(limit)
            }
            sqlLimit = (sqlLimit * 2).coerceAtMost(MAX_HISTORY_ITEMS)
        }
    }

    private fun loadLatestRssCatalogHistoryWindow(
        query: String? = null,
        limit: Int,
    ): List<AnyReadingHistory> {
        if (limit <= 0) return emptyList()
        var sqlLimit = limit.toLong()
        while (true) {
            val searchRows = if (query.isNullOrBlank()) {
                rssSearchQueries.getPage(sqlLimit, 0L).executeAsList()
            } else {
                rssSearchQueries.searchByName(query, query, query, sqlLimit, 0L).executeAsList()
            }
            val catalogRows = if (query.isNullOrBlank()) {
                rssCatalogQueries.getPage(sqlLimit, 0L).executeAsList()
            } else {
                rssCatalogQueries.searchByName(query, query, query, sqlLimit, 0L).executeAsList()
            }
            val merged = (searchRows.map { it.toHistory() } + catalogRows.map { it.toHistory() })
                .latestByCatalogKey()
            if (merged.size >= limit ||
                (searchRows.size.toLong() < sqlLimit && catalogRows.size.toLong() < sqlLimit) ||
                sqlLimit >= MAX_HISTORY_ITEMS
            ) {
                return merged.take(limit)
            }
            sqlLimit = (sqlLimit * 2).coerceAtMost(MAX_HISTORY_ITEMS)
        }
    }


    private fun loadAllThreadHistory(query: String? = null): List<ThreadReadingHistory> {
        val histories = mutableListOf<ThreadReadingHistory>()
        var offset = 0L

        while (true) {
            val batch = if (query.isNullOrBlank()) {
                queries.getPage(COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            } else {
                queries.searchByName(query, COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            }

            if (batch.isEmpty()) break
            histories += batch.map { it.toHistory() }
            if (batch.size < COMBINED_HISTORY_BATCH_SIZE.toInt()) break
            offset += batch.size
        }

        return histories
    }

    private fun loadAllTagHistory(query: String? = null): List<TagMangaReadingHistory> {
        val histories = mutableListOf<TagMangaReadingHistory>()
        var offset = 0L

        while (true) {
            val batch = if (query.isNullOrBlank()) {
                mangaTagQueries.getPage(COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            } else {
                mangaTagQueries.searchByName(query, query, COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            }

            if (batch.isEmpty()) break
            histories += batch.map { it.toHistory() }
            if (batch.size < COMBINED_HISTORY_BATCH_SIZE.toInt()) break
            offset += batch.size
        }

        return histories
    }

    private fun loadAllTagCatalogHistory(query: String? = null): List<TagCatalogReadingHistory> {
        val histories = mutableListOf<TagCatalogReadingHistory>()
        var offset = 0L

        while (true) {
            val batch = if (query.isNullOrBlank()) {
                tagCatalogQueries.getPage(COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            } else {
                tagCatalogQueries.searchByName(query, query, COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            }

            if (batch.isEmpty()) break
            histories += batch.map { it.toHistory() }
            if (batch.size < COMBINED_HISTORY_BATCH_SIZE.toInt()) break
            offset += batch.size
        }

        return histories
    }

    private fun loadLatestTagCatalogHistory(query: String? = null): List<AnyReadingHistory> {
        return (loadAllTagHistory(query) + loadAllTagCatalogHistory(query)).latestByCatalogKey()
    }

    private fun loadAllRssSearchHistory(query: String? = null): List<RssSearchReadingHistory> {
        val histories = mutableListOf<RssSearchReadingHistory>()
        var offset = 0L

        while (true) {
            val batch = if (query.isNullOrBlank()) {
                rssSearchQueries.getPage(COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            } else {
                rssSearchQueries.searchByName(query, query, query, COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            }

            if (batch.isEmpty()) break
            histories += batch.map { it.toHistory() }
            if (batch.size < COMBINED_HISTORY_BATCH_SIZE.toInt()) break
            offset += batch.size
        }

        return histories
    }

    private fun loadAllRssCatalogHistory(query: String? = null): List<RssCatalogReadingHistory> {
        val histories = mutableListOf<RssCatalogReadingHistory>()
        var offset = 0L

        while (true) {
            val batch = if (query.isNullOrBlank()) {
                rssCatalogQueries.getPage(COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            } else {
                rssCatalogQueries.searchByName(query, query, query, COMBINED_HISTORY_BATCH_SIZE, offset).executeAsList()
            }

            if (batch.isEmpty()) break
            histories += batch.map { it.toHistory() }
            if (batch.size < COMBINED_HISTORY_BATCH_SIZE.toInt()) break
            offset += batch.size
        }

        return histories
    }

    private fun loadLatestRssCatalogHistory(query: String? = null): List<AnyReadingHistory> {
        return (loadAllRssSearchHistory(query) + loadAllRssCatalogHistory(query)).latestByCatalogKey()
    }

    private fun List<AnyReadingHistory>.latestByCatalogKey(): List<AnyReadingHistory> {
        return groupBy { history ->
            when (history) {
                is TagMangaReadingHistory -> "tag:${history.tagId.value}"
                is TagCatalogReadingHistory -> "tag:${history.tagId.value}"
                is RssSearchReadingHistory -> "rss:${history.subscriptionId}"
                is RssCatalogReadingHistory -> "rss:${history.subscriptionId}"
                else -> "other:${history.lastVisitTime}"
            }
        }.values
            .mapNotNull { it.maxByOrNull(AnyReadingHistory::lastVisitTime) }
            .sortedByDescending { it.lastVisitTime }
    }
}

// Legacy writes may reuse the same millisecond as a precise position. Never attach that older detail to the new row.
internal fun Database.storeTextPositionDetail(tid: Long, type: String, scope: Long, origin: String,
    at: Long, author: Long?, source: String?, occurrence: Long?) {
    if (author == null) readingHistoryQueries.clearTextAnchorAt(tid, type, scope, origin, at)
    else readingHistoryQueries.saveTextAnchor(tid, type, scope, origin, at, author, source, occurrence)
}

internal fun Database.storeImagePositionDetail(pid: Long, at: Long, floor: Long?, source: String?,
    occurrence: Long?, page: Long?, author: Long?) {
    if (floor != null && source != null && occurrence != null && page != null) {
        imageReadingHistoryQueries.saveAnchor(pid, at, floor, source, occurrence, page, author)
    } else {
        imageReadingHistoryQueries.clearAnchorAt(pid, at)
    }
}
