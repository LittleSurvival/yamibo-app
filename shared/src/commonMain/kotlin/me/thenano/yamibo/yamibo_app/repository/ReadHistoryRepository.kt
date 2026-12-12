package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.MangaTagReadingHistory
import me.thenano.yamibo.yamibo_app.ReadingHistory
import me.thenano.yamibo.yamibo_app.RssCatalogReadingHistory
import me.thenano.yamibo.yamibo_app.RssSearchReadingHistory
import me.thenano.yamibo.yamibo_app.TagCatalogReadingHistory
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.rss.rssSearchSubscriptionSyncId
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis

/**
 * Repository for tracking reading history and precise scroll positions.
 *
 * Uses content-anchor positioning for accurate reading position restoration.
 */
interface ReadHistoryRepository {

    data class LastVisitLookup(
        val itemId: Long,
        val targetType: FavoriteStoreRepository.FavoriteTargetType,
        val targetId: Long,
        val authorId: UserId? = null,
    )

    /** Common wrapper/interface for merging multiple types of reading history */
    sealed interface AnyReadingHistory {
        val lastVisitTime: Long
    }

    sealed interface HistoryFilter {
        data object All : HistoryFilter
        data class Forum(val forumId: ForumId) : HistoryFilter
        data object Tag : HistoryFilter
        data object Rss : HistoryFilter
    }

    data class HistoryFilterCount(
        val filter: HistoryFilter,
        val label: String,
        val count: Long,
    )

    data class ReadingDurationDay(
        val dateKey: String,
        val durationMillis: Long,
    )

    enum class ThreadEntryType {
        Normal,
        Novel;

        companion object {
            fun fromStorage(value: String?): ThreadEntryType {
                return entries.firstOrNull { it.name == value } ?: Normal
            }
        }
    }

    enum class ThreadHistoryOrigin {
        Direct,
        TagCatalog,
        RssCatalog;

        companion object {
            fun fromStorage(value: String?): ThreadHistoryOrigin {
                return entries.firstOrNull { it.name == value } ?: Direct
            }
        }
    }

    /** Full reading history entry with anchor-based positioning data */
    data class ThreadReadingHistory(
        val threadType: ThreadEntryType,
        val threadName: String,
        val threadId: ThreadId,
        val threadCover: String?,
        val lastUpdatedTime: Long?,
        val forumName: String?,
        val forumId: ForumId?,
        val authorId: UserId?,
        val page: Int,
        val postId: PostId,
        val postTitle: String,

        val anchorPostId: Long,
        val anchorPostRatio: Float? = null,

        val anchorBlockId: String? = null,
        val anchorBlockType: String? = null,
        val anchorBlockRatio: Float? = null,

        val globalScrollY: Int? = null,
        val viewportHeight: Int? = null,
        val firstVisibleItemIndex: Int? = null,
        val firstVisibleItemOffset: Int? = null,
        val historyOrigin: ThreadHistoryOrigin = ThreadHistoryOrigin.Direct,

        override val lastVisitTime: Long,
        val floorAuthor: UserId? = null,
        val imageSource: String? = null,
        val imageOccurrence: Int? = null,
    ) : AnyReadingHistory

    suspend fun getLatestTextPosition(tid: ThreadId): ThreadReadingHistory?

    /** Save or update a reading position */
    suspend fun savePosition(history: ThreadReadingHistory)

    /** Get saved position for a given thread */
    suspend fun getPosition(
        tid: ThreadId,
        threadType: ThreadEntryType,
        authorId: UserId? = null,
    ): ThreadReadingHistory?

    suspend fun getLastVisitTimes(
        lookups: Collection<LastVisitLookup>,
        isMangaMode: Boolean,
    ): Map<Long, Long> {
        return buildMap {
            lookups.forEach { lookup ->
                val lastVisitTime = when (lookup.targetType) {
                    FavoriteStoreRepository.FavoriteTargetType.ThreadNormal -> getPosition(
                        ThreadId(lookup.targetId.toInt()),
                        ThreadEntryType.Normal,
                    )?.lastVisitTime
                    FavoriteStoreRepository.FavoriteTargetType.ThreadNovel -> getPosition(
                        ThreadId(lookup.targetId.toInt()),
                        ThreadEntryType.Novel,
                        lookup.authorId,
                    )?.lastVisitTime
                    FavoriteStoreRepository.FavoriteTargetType.TagManga -> if (isMangaMode) {
                        getTagMangaReaderModeHistoryPosition(TagId(lookup.targetId.toInt()))?.lastVisitTime
                    } else {
                        getTagCatalogThreadHistoryPosition(TagId(lookup.targetId.toInt()))?.lastVisitTime
                    }
                    FavoriteStoreRepository.FavoriteTargetType.RssSearch -> if (isMangaMode) {
                        getRssSearchReaderModeHistoryPosition(lookup.targetId)?.lastVisitTime
                    } else {
                        getRssCatalogThreadHistoryPosition(lookup.targetId)?.lastVisitTime
                    }
                }
                put(lookup.itemId, lastVisitTime ?: 0L)
            }
        }
    }

    /** Get a page of history entries (newest first) */
    suspend fun getHistoryPage(page: Int, pageSize: Int = 20): List<ThreadReadingHistory>

    /** Total number of history entries */
    suspend fun getHistoryCount(): Long

    /** Delete a single history entry */
    suspend fun deleteHistory(
        tid: ThreadId,
        threadType: ThreadEntryType,
        authorId: UserId? = null,
    )

    /** Delete all history entries */
    suspend fun deleteAll()

    /** Search history entries by thread name (newest first) */
    suspend fun searchHistory(query: String, page: Int, pageSize: Int = 20): List<ThreadReadingHistory>

    /** Count search results */
    suspend fun searchHistoryCount(query: String): Long

    /** Delete multiple history entries by thread IDs */
    suspend fun deleteHistoryBatch(items: List<ThreadReadingHistory>)

    // Combined History Queries

    /** Get a combined page of history entries mixing Thread and TagManga (newest first) */
    suspend fun getCombinedHistoryPage(page: Int, pageSize: Int = 20): List<AnyReadingHistory>

    /** Total number of combined history entries */
    suspend fun getCombinedHistoryCount(): Long

    suspend fun getCombinedHistoryPageByFilter(
        filter: HistoryFilter,
        page: Int,
        pageSize: Int = 20,
    ): List<AnyReadingHistory>

    suspend fun getCombinedHistoryCountByFilter(filter: HistoryFilter): Long

    suspend fun getCombinedHistoryFilterCounts(): List<HistoryFilterCount>

    suspend fun getCombinedHistoryPageByFilters(
        filters: Set<HistoryFilter>,
        page: Int,
        pageSize: Int = 20,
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

    suspend fun getCombinedHistoryCountByFilters(filters: Set<HistoryFilter>): Long {
        val normalized = filters.filterNot { it == HistoryFilter.All }.toSet()
        if (normalized.isEmpty()) return getCombinedHistoryCount()
        var total = 0L
        for (filter in normalized) {
            total += getCombinedHistoryCountByFilter(filter)
        }
        return total
    }

    /** Search combined history entries by title/tag (newest first) */
    suspend fun searchCombinedHistory(query: String, page: Int, pageSize: Int = 20): List<AnyReadingHistory>

    /** Count combined search results */
    suspend fun searchCombinedHistoryCount(query: String): Long

    /** Batch delete combined history entries (based on their type-specific IDs) */
    suspend fun deleteCombinedHistoryBatch(items: List<AnyReadingHistory>)

    /** Delete all history entries across all types */
    suspend fun deleteAllCombinedHistory()

    suspend fun recordReadingDuration(dateKey: String, durationMillis: Long)

    suspend fun getReadingDurationDays(startDateKey: String, endDateKey: String): List<ReadingDurationDay>

    suspend fun getReadingDurationTotal(startDateKey: String, endDateKey: String): Long

    /** Full reading history entry specifically for image posts (manga forum) */
    data class ImageReadingHistory(
        val postId: PostId,
        val threadId: ThreadId,
        val pageIndex: Int,
        val totalPages: Int,
        val firstVisibleItemIndex: Int? = null,
        val firstVisibleItemOffset: Int? = null,
        override val lastVisitTime: Long,
        val anchor: ImageAnchor? = null,
    ) : AnyReadingHistory

    data class ImageAnchor(
        val floorPid: PostId,
        val sourceId: String,
        val occurrence: Int,
        val forumPage: Int,
        val scopeAuthor: UserId?,
    )

    suspend fun getLatestImagePosition(tid: ThreadId): ImageReadingHistory?

    /** Rejoin a catalog position with the image snapshot saved by the same reader observation. */
    suspend fun getImagePositionAt(tid: ThreadId, observedAt: Long): ImageReadingHistory? =
        getLatestImagePosition(tid)?.takeIf { it.lastVisitTime == observedAt }

    /** Run the caller's chapter reset with the matching snapshot deletion in the same database transaction. */
    suspend fun deleteImagePositionAt(
        tid: ThreadId, observedAt: Long, applyDelete: (ImageReadingHistory, () -> Unit) -> Unit,
    ): Boolean = false

    /** Save or update a position for an image reading session */
    suspend fun saveImagePosition(history: ImageReadingHistory)

    /** Get saved position for a given post ID */
    suspend fun getImagePosition(postId: PostId): ImageReadingHistory?

    /** Reading history entry for manga tag reading mode (keyed by tagId) */
    data class TagMangaReadingHistory(
        val tagId: TagId,
        val tagName: String,
        val tagPage: Int,
        val threadId: ThreadId,
        val threadTitle: String,
        val threadImagePageIndex: Int,
        val threadImageTotalPages: Int,
        val firstVisibleItemIndex: Int? = null,
        val firstVisibleItemOffset: Int? = null,
        override val lastVisitTime: Long,
        val coverUrl: String? = null
    ) : AnyReadingHistory

    /** Non-manga catalog reading history for a tag detail thread entry. */
    data class TagCatalogReadingHistory(
        val tagId: TagId,
        val tagName: String,
        val tagPage: Int,
        val threadId: ThreadId,
        val threadTitle: String,
        val threadPage: Int,
        val postId: PostId,
        val postTitle: String,
        val authorId: UserId? = null,
        val anchorPostId: Long = postId.value.toLong(),
        val anchorPostRatio: Float? = null,
        val anchorBlockId: String? = null,
        val anchorBlockType: String? = null,
        val anchorBlockRatio: Float? = null,
        val viewportHeight: Int? = null,
        val firstVisibleItemIndex: Int? = null,
        val firstVisibleItemOffset: Int? = null,
        override val lastVisitTime: Long,
        val coverUrl: String? = null,
    ) : AnyReadingHistory

    /** Save or update manga tag reading position */
    suspend fun saveTagMangaReaderModeHistory(history: TagMangaReadingHistory)

    /** Get saved manga tag position for a given tag ID */
    suspend fun getTagMangaReaderModeHistoryPosition(tagId: TagId): TagMangaReadingHistory?

    /** Delete manga tag reading history */
    suspend fun deleteMangaTagHistory(tagId: TagId)

    suspend fun saveTagCatalogThreadHistory(history: TagCatalogReadingHistory)

    suspend fun getTagCatalogThreadHistoryPosition(tagId: TagId): TagCatalogReadingHistory?

    suspend fun deleteTagCatalogThreadHistory(tagId: TagId)

    /** Reading history entry for RSS search catalog reading mode (keyed by subscriptionId) */
    data class RssSearchReadingHistory(
        val subscriptionId: Long,
        val subscriptionTitle: String,
        val subscriptionQuery: String,
        val subscriptionPage: Int,
        val threadId: ThreadId,
        val threadTitle: String,
        val threadImagePageIndex: Int,
        val threadImageTotalPages: Int,
        val firstVisibleItemIndex: Int? = null,
        val firstVisibleItemOffset: Int? = null,
        override val lastVisitTime: Long,
        val coverUrl: String? = null,
    ) : AnyReadingHistory

    data class RssCatalogReadingHistory(
        val subscriptionId: Long,
        val subscriptionTitle: String,
        val subscriptionQuery: String,
        val subscriptionPage: Int,
        val threadId: ThreadId,
        val threadTitle: String,
        val threadPage: Int,
        val postId: PostId,
        val postTitle: String,
        val authorId: UserId? = null,
        val anchorPostId: Long = postId.value.toLong(),
        val anchorPostRatio: Float? = null,
        val anchorBlockId: String? = null,
        val anchorBlockType: String? = null,
        val anchorBlockRatio: Float? = null,
        val viewportHeight: Int? = null,
        val firstVisibleItemIndex: Int? = null,
        val firstVisibleItemOffset: Int? = null,
        override val lastVisitTime: Long,
        val coverUrl: String? = null,
    ) : AnyReadingHistory

    suspend fun saveRssSearchReaderModeHistory(history: RssSearchReadingHistory)

    suspend fun getRssSearchReaderModeHistoryPosition(subscriptionId: Long): RssSearchReadingHistory?

    suspend fun deleteRssSearchHistory(subscriptionId: Long)

    suspend fun saveRssCatalogThreadHistory(history: RssCatalogReadingHistory)

    suspend fun getRssCatalogThreadHistoryPosition(subscriptionId: Long): RssCatalogReadingHistory?

    suspend fun deleteRssCatalogThreadHistory(subscriptionId: Long)

    /** Complete backing-table snapshots used to build atomic AppSync delete batches. */
    suspend fun getAllImageHistoryForSync(): List<ImageReadingHistory> = emptyList()
    suspend fun getAllTagMangaHistoryForSync(): List<TagMangaReadingHistory> = emptyList()
    suspend fun getAllTagCatalogHistoryForSync(): List<TagCatalogReadingHistory> = emptyList()
    suspend fun getAllRssSearchHistoryForSync(): List<RssSearchReadingHistory> = emptyList()
    suspend fun getAllRssCatalogHistoryForSync(): List<RssCatalogReadingHistory> = emptyList()

    /** Resolves a device-local RSS row id to the subscription's cloud identity. */
    suspend fun getRssSubscriptionSyncId(subscriptionId: Long): String? = null
}

internal class SqlDelightReadHistoryRepository(
    private val db: Database,
) : ReadHistoryRepository, SynchronousReaderPersistence {
    private companion object {
        const val COMBINED_HISTORY_BATCH_SIZE = 500L
        const val MAX_HISTORY_ITEMS = 2000L
    }

    private val queries = db.readingHistoryQueries
    private val readingTimeQueries = db.readingTimeStatQueries

    override suspend fun savePosition(history: ReadHistoryRepository.ThreadReadingHistory) {
        savePositionSynchronously(history)
    }

    override fun threadHistoryForDeletion(tid: ThreadId, type: ReadHistoryRepository.ThreadEntryType, author: UserId?) =
        queries.getAllByThreadKey(tid.value.toLong(), type.name, author?.value?.toLong() ?: 0L)
            .executeAsList().map { it.toHistory() }

    override fun allThreadHistoryForDeletion() = queries.getAllForBackup().executeAsList().map { it.toHistory() }

    private fun lastVisitForOrigin(history: ReadHistoryRepository.ThreadReadingHistory): Long? =
        queries.timeOfOrigin(history.threadId.value.toLong(), history.threadType.name,
            history.authorId?.value?.toLong() ?: 0L, history.historyOrigin.name).executeAsOneOrNull()

    override fun savePositionSynchronously(history: ReadHistoryRepository.ThreadReadingHistory): Long? =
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
        lookups: Collection<ReadHistoryRepository.LastVisitLookup>,
        isMangaMode: Boolean,
    ): Map<Long, Long> {
        if (lookups.isEmpty()) return emptyMap()
        val threadLookups = lookups.filter {
            it.targetType == FavoriteStoreRepository.FavoriteTargetType.ThreadNormal ||
                it.targetType == FavoriteStoreRepository.FavoriteTargetType.ThreadNovel
        }
        val threadRows = threadLookups.map { it.targetId }.distinct().takeIf { it.isNotEmpty() }
            ?.let { queries.getByThreadIds(it).executeAsList() }
            .orEmpty()
            .associateBy {
                Triple(
                    it.threadId,
                    ReadHistoryRepository.ThreadEntryType.fromStorage(it.threadType),
                    it.authorId,
                )
            }
        val tagLookups = lookups.filter {
            it.targetType == FavoriteStoreRepository.FavoriteTargetType.TagManga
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
            it.targetType == FavoriteStoreRepository.FavoriteTargetType.RssSearch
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
                FavoriteStoreRepository.FavoriteTargetType.ThreadNormal ->
                    threadRows[Triple(lookup.targetId, ReadHistoryRepository.ThreadEntryType.Normal, 0L)]?.lastVisitTime
                FavoriteStoreRepository.FavoriteTargetType.ThreadNovel ->
                    threadRows[Triple(
                        lookup.targetId,
                        ReadHistoryRepository.ThreadEntryType.Novel,
                        lookup.authorId?.value?.toLong() ?: 0L,
                    )]?.lastVisitTime
                FavoriteStoreRepository.FavoriteTargetType.TagManga -> tagTimes[lookup.targetId]
                FavoriteStoreRepository.FavoriteTargetType.RssSearch -> rssTimes[lookup.targetId]
            }
            lookup.itemId to (value ?: 0L)
        }
    }


    override suspend fun getPosition(
        tid: ThreadId,
        threadType: ReadHistoryRepository.ThreadEntryType,
        authorId: UserId?
    ): ReadHistoryRepository.ThreadReadingHistory? {
        return queries.getByThreadKey(
            threadId = tid.value.toLong(),
            threadType = threadType.name,
            authorId = authorId?.value?.toLong() ?: 0L
        ).executeAsOneOrNull()?.toAnchoredHistory()
    }

    override suspend fun getLatestTextPosition(tid: ThreadId) =
        queries.latestDirectInThread(tid.value.toLong()).executeAsOneOrNull()?.toAnchoredHistory()

    private fun ReadingHistory.toAnchoredHistory(): ReadHistoryRepository.ThreadReadingHistory {
        val basic = toHistory()
        val anchor = queries.getTextAnchor(threadId, threadType, authorId, historyOrigin, lastVisitTime)
            .executeAsOneOrNull() ?: return basic
        return basic.copy(floorAuthor = UserId(anchor.floorAuthor.toInt()), imageSource = anchor.imageSource,
            imageOccurrence = anchor.occurrence?.toInt())
    }

    override suspend fun getHistoryPage(
        page: Int,
        pageSize: Int
    ): List<ReadHistoryRepository.ThreadReadingHistory> {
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
        threadType: ReadHistoryRepository.ThreadEntryType,
        authorId: UserId?
    ) {
        getPosition(tid, threadType, authorId)?.let(::deleteHistorySynchronously)
    }

    override fun deleteHistorySynchronously(history: ReadHistoryRepository.ThreadReadingHistory) {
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
    ): List<ReadHistoryRepository.ThreadReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        return queries.searchByName(query, pageSize.toLong(), offset.toLong())
            .executeAsList()
            .map { it.toHistory() }
    }

    override suspend fun searchHistoryCount(query: String): Long {
        return queries.countByName(query).executeAsOne()
    }

    override suspend fun deleteHistoryBatch(items: List<ReadHistoryRepository.ThreadReadingHistory>) {
        deleteHistoryBatchSynchronously(items)
    }

    override fun deleteHistoryBatchSynchronously(items: List<ReadHistoryRepository.ThreadReadingHistory>) {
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

    private fun ReadingHistory.toHistory(): ReadHistoryRepository.ThreadReadingHistory {
        return ReadHistoryRepository.ThreadReadingHistory(
            threadType = ReadHistoryRepository.ThreadEntryType.fromStorage(threadType),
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
            historyOrigin = ReadHistoryRepository.ThreadHistoryOrigin.fromStorage(historyOrigin),
            lastVisitTime = lastVisitTime
        )
    }

    private val imageQueries = db.imageReadingHistoryQueries

    override suspend fun saveImagePosition(history: ReadHistoryRepository.ImageReadingHistory) {
        saveImagePositionSynchronously(history)
    }

    override fun saveImagePositionSynchronously(history: ReadHistoryRepository.ImageReadingHistory): Long? =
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

    override suspend fun getImagePosition(postId: PostId): ReadHistoryRepository.ImageReadingHistory? {
        return imageQueries.getByPostId(postId.value.toLong()).executeAsOneOrNull()?.toReaderPosition()
    }

    override suspend fun getLatestImagePosition(tid: ThreadId) =
        imageQueries.latestInThread(tid.value.toLong()).executeAsOneOrNull()?.toReaderPosition()

    override suspend fun getImagePositionAt(tid: ThreadId, observedAt: Long) =
        imageQueries.atObservation(tid.value.toLong(), observedAt).executeAsOneOrNull()?.toReaderPosition()

    override suspend fun deleteImagePositionAt(
        tid: ThreadId, observedAt: Long, applyDelete: (ReadHistoryRepository.ImageReadingHistory, () -> Unit) -> Unit,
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

    private fun me.thenano.yamibo.yamibo_app.ImageReadingHistory.toReaderPosition(): ReadHistoryRepository.ImageReadingHistory {
        val anchor = imageQueries.getAnchor(postId, lastVisitTime).executeAsOneOrNull()
        return ReadHistoryRepository.ImageReadingHistory(
            postId = PostId(postId.toInt()), threadId = ThreadId(threadId.toInt()),
            pageIndex = pageIndex.toInt(), totalPages = totalPages.toInt(),
            firstVisibleItemIndex = firstVisibleItemIndex?.toInt(), firstVisibleItemOffset = firstVisibleItemOffset?.toInt(),
            lastVisitTime = lastVisitTime, anchor = anchor?.let {
                ReadHistoryRepository.ImageAnchor(PostId(it.floorPid.toInt()), it.sourceId, it.occurrence.toInt(),
                    it.page.toInt(), it.authorId?.let { uid -> UserId(uid.toInt()) })
            },
        )
    }

    private val mangaTagQueries = db.mangaTagReadingHistoryQueries
    private val tagCatalogQueries = db.tagCatalogReadingHistoryQueries

    override suspend fun saveTagMangaReaderModeHistory(history: ReadHistoryRepository.TagMangaReadingHistory) {
        saveTagMangaReaderModeHistorySynchronously(history)
    }

    override fun saveTagMangaReaderModeHistorySynchronously(
        history: ReadHistoryRepository.TagMangaReadingHistory,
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

    override suspend fun getTagMangaReaderModeHistoryPosition(tagId: TagId): ReadHistoryRepository.TagMangaReadingHistory? {
        val history = mangaTagQueries.getByTagId(tagId.value.toLong()).executeAsOneOrNull()
        return history?.let {
            ReadHistoryRepository.TagMangaReadingHistory(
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

    override suspend fun saveTagCatalogThreadHistory(history: ReadHistoryRepository.TagCatalogReadingHistory) {
        saveTagCatalogThreadHistorySynchronously(history)
    }

    override fun saveTagCatalogThreadHistorySynchronously(
        history: ReadHistoryRepository.TagCatalogReadingHistory,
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

    override suspend fun getTagCatalogThreadHistoryPosition(tagId: TagId): ReadHistoryRepository.TagCatalogReadingHistory? {
        return tagCatalogQueries.getByTagId(tagId.value.toLong()).executeAsOneOrNull()?.toHistory()
    }

    override suspend fun deleteTagCatalogThreadHistory(tagId: TagId) {
        deleteTagCatalogThreadHistorySynchronously(tagId)
    }

    override fun deleteTagCatalogThreadHistorySynchronously(tagId: TagId) {
        tagCatalogQueries.getByTagId(tagId.value.toLong()).executeAsOneOrNull()?.let { history ->
            queries.deleteByThreadOrigin(
                threadId = history.threadId,
                threadType = ReadHistoryRepository.ThreadEntryType.Normal.name,
                authorId = history.authorId ?: 0L,
                historyOrigin = ReadHistoryRepository.ThreadHistoryOrigin.TagCatalog.name,
            )
        }
        tagCatalogQueries.deleteByTagId(tagId.value.toLong())
    }

    private val rssSearchQueries = db.rssSearchReadingHistoryQueries
    private val rssCatalogQueries = db.rssCatalogReadingHistoryQueries

    override suspend fun saveRssSearchReaderModeHistory(history: ReadHistoryRepository.RssSearchReadingHistory) {
        saveRssSearchReaderModeHistorySynchronously(history)
    }

    override fun saveRssSearchReaderModeHistorySynchronously(
        history: ReadHistoryRepository.RssSearchReadingHistory,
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

    override suspend fun getRssSearchReaderModeHistoryPosition(subscriptionId: Long): ReadHistoryRepository.RssSearchReadingHistory? {
        return rssSearchQueries.getBySubscriptionId(subscriptionId).executeAsOneOrNull()?.toHistory()
    }

    override suspend fun deleteRssSearchHistory(subscriptionId: Long) {
        deleteRssSearchHistorySynchronously(subscriptionId)
    }

    override fun deleteRssSearchHistorySynchronously(subscriptionId: Long) {
        rssSearchQueries.deleteBySubscriptionId(subscriptionId)
    }

    override suspend fun saveRssCatalogThreadHistory(history: ReadHistoryRepository.RssCatalogReadingHistory) {
        saveRssCatalogThreadHistorySynchronously(history)
    }

    override fun saveRssCatalogThreadHistorySynchronously(
        history: ReadHistoryRepository.RssCatalogReadingHistory,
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

    override suspend fun getRssCatalogThreadHistoryPosition(subscriptionId: Long): ReadHistoryRepository.RssCatalogReadingHistory? {
        return rssCatalogQueries.getBySubscriptionId(subscriptionId).executeAsOneOrNull()?.toHistory()
    }

    override suspend fun deleteRssCatalogThreadHistory(subscriptionId: Long) {
        deleteRssCatalogThreadHistorySynchronously(subscriptionId)
    }

    override fun deleteRssCatalogThreadHistorySynchronously(subscriptionId: Long) {
        rssCatalogQueries.getBySubscriptionId(subscriptionId).executeAsOneOrNull()?.let { history ->
            queries.deleteByThreadOrigin(
                threadId = history.threadId,
                threadType = ReadHistoryRepository.ThreadEntryType.Normal.name,
                authorId = history.authorId ?: 0L,
                historyOrigin = ReadHistoryRepository.ThreadHistoryOrigin.RssCatalog.name,
            )
        }
        rssCatalogQueries.deleteBySubscriptionId(subscriptionId)
    }

    private fun RssSearchReadingHistory.toHistory(): ReadHistoryRepository.RssSearchReadingHistory {
        return ReadHistoryRepository.RssSearchReadingHistory(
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

    private fun RssCatalogReadingHistory.toHistory(): ReadHistoryRepository.RssCatalogReadingHistory {
        return ReadHistoryRepository.RssCatalogReadingHistory(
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

    private fun MangaTagReadingHistory.toHistory(): ReadHistoryRepository.TagMangaReadingHistory {
        return ReadHistoryRepository.TagMangaReadingHistory(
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

    private fun TagCatalogReadingHistory.toHistory(): ReadHistoryRepository.TagCatalogReadingHistory {
        return ReadHistoryRepository.TagCatalogReadingHistory(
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
    ): List<ReadHistoryRepository.AnyReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        val windowSize = offset + pageSize
        val threads = loadThreadHistoryWindow(limit = windowSize)
        val tags = loadLatestTagCatalogHistoryWindow(limit = windowSize)
        val rss = loadLatestRssCatalogHistoryWindow(limit = windowSize)
        return (threads + tags + rss)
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
        filter: ReadHistoryRepository.HistoryFilter,
        page: Int,
        pageSize: Int
    ): List<ReadHistoryRepository.AnyReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        return when (filter) {
            ReadHistoryRepository.HistoryFilter.All -> getCombinedHistoryPage(page, pageSize)
            is ReadHistoryRepository.HistoryFilter.Forum -> queries.getPageByForumId(
                filter.forumId.value.toLong(),
                pageSize.toLong(),
                offset.toLong(),
            ).executeAsList().map { it.toHistory() }
            ReadHistoryRepository.HistoryFilter.Tag -> loadLatestTagCatalogHistoryWindow(limit = offset + pageSize)
                .drop(offset)
                .take(pageSize)
            ReadHistoryRepository.HistoryFilter.Rss -> loadLatestRssCatalogHistoryWindow(limit = offset + pageSize)
                .drop(offset)
                .take(pageSize)
        }
    }

    override suspend fun getCombinedHistoryCountByFilter(filter: ReadHistoryRepository.HistoryFilter): Long {
        return when (filter) {
            ReadHistoryRepository.HistoryFilter.All -> getCombinedHistoryCount()
            is ReadHistoryRepository.HistoryFilter.Forum -> queries.countByForumId(filter.forumId.value.toLong()).executeAsOne()
            ReadHistoryRepository.HistoryFilter.Tag -> queries.countLatestTags().executeAsOne()
            ReadHistoryRepository.HistoryFilter.Rss -> queries.countLatestRss().executeAsOne()
        }
    }

    override suspend fun getCombinedHistoryFilterCounts(): List<ReadHistoryRepository.HistoryFilterCount> {
        val forumCounts = queries.getForumCounts().executeAsList().map { row ->
            val forumId = row.forumId
            ReadHistoryRepository.HistoryFilterCount(
                filter = ReadHistoryRepository.HistoryFilter.Forum(ForumId(forumId.toInt())),
                label = row.forumName?.takeIf { it.isNotBlank() } ?: "Forum $forumId",
                count = row.count,
            )
        }
        val tagCount = queries.countLatestTags().executeAsOne()
        val rssCount = queries.countLatestRss().executeAsOne()
        return buildList {
            add(
                ReadHistoryRepository.HistoryFilterCount(
                    filter = ReadHistoryRepository.HistoryFilter.All,
                    label = i18n("全部"),
                    count = getCombinedHistoryCount(),
                )
            )
            addAll(forumCounts)
            if (tagCount > 0L) {
                add(
                    ReadHistoryRepository.HistoryFilterCount(
                        filter = ReadHistoryRepository.HistoryFilter.Tag,
                        label = "Tag",
                        count = tagCount,
                    )
                )
            }
            if (rssCount > 0L) {
                add(
                    ReadHistoryRepository.HistoryFilterCount(
                        filter = ReadHistoryRepository.HistoryFilter.Rss,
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
    ): List<ReadHistoryRepository.AnyReadingHistory> {
        val offset = (page - 1).coerceAtLeast(0) * pageSize
        val windowSize = offset + pageSize
        val threads = loadThreadHistoryWindow(query, windowSize)
        val tags = loadLatestTagCatalogHistoryWindow(query, windowSize)
        val rss = loadLatestRssCatalogHistoryWindow(query, windowSize)
        return (threads + tags + rss)
            .sortedByDescending { it.lastVisitTime }
            .drop(offset)
            .take(pageSize)
    }

    override suspend fun searchCombinedHistoryCount(query: String): Long {
        return queries.countByName(query).executeAsOne() +
            queries.countLatestTagsByName(query).executeAsOne() +
            queries.countLatestRssByName(query).executeAsOne()
    }

    override suspend fun deleteCombinedHistoryBatch(items: List<ReadHistoryRepository.AnyReadingHistory>) {
        deleteCombinedHistoryBatchSynchronously(items)
    }

    override fun deleteCombinedHistoryBatchSynchronously(items: List<ReadHistoryRepository.AnyReadingHistory>) {
        val mangaTagIds = items.filterIsInstance<ReadHistoryRepository.TagMangaReadingHistory>()
            .map { it.tagId.value.toLong() }.distinct()
        val tagCatalogIds = items.filterIsInstance<ReadHistoryRepository.TagCatalogReadingHistory>()
            .map { it.tagId.value.toLong() }.distinct()
        val rssSearchIds = items.filterIsInstance<ReadHistoryRepository.RssSearchReadingHistory>()
            .map { it.subscriptionId }.distinct()
        val rssCatalogIds = items.filterIsInstance<ReadHistoryRepository.RssCatalogReadingHistory>()
            .map { it.subscriptionId }.distinct()

        items.filterIsInstance<ReadHistoryRepository.ThreadReadingHistory>().forEach { item ->
            queries.deleteByThreadKey(
                threadId = item.threadId.value.toLong(),
                threadType = item.threadType.name,
                authorId = item.authorId?.value?.toLong() ?: 0L
            )
        }
        items.filterIsInstance<ReadHistoryRepository.ImageReadingHistory>().forEach {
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
        ReadHistoryRepository.ImageReadingHistory(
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
    ): List<ReadHistoryRepository.ReadingDurationDay> {
        return readingTimeQueries.getRange(startDateKey, endDateKey)
            .executeAsList()
            .map {
                ReadHistoryRepository.ReadingDurationDay(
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
    ): List<ReadHistoryRepository.ThreadReadingHistory> {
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
    ): List<ReadHistoryRepository.AnyReadingHistory> {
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
    ): List<ReadHistoryRepository.AnyReadingHistory> {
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


    private fun loadAllThreadHistory(query: String? = null): List<ReadHistoryRepository.ThreadReadingHistory> {
        val histories = mutableListOf<ReadHistoryRepository.ThreadReadingHistory>()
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

    private fun loadAllTagHistory(query: String? = null): List<ReadHistoryRepository.TagMangaReadingHistory> {
        val histories = mutableListOf<ReadHistoryRepository.TagMangaReadingHistory>()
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

    private fun loadAllTagCatalogHistory(query: String? = null): List<ReadHistoryRepository.TagCatalogReadingHistory> {
        val histories = mutableListOf<ReadHistoryRepository.TagCatalogReadingHistory>()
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

    private fun loadLatestTagCatalogHistory(query: String? = null): List<ReadHistoryRepository.AnyReadingHistory> {
        return (loadAllTagHistory(query) + loadAllTagCatalogHistory(query)).latestByCatalogKey()
    }

    private fun loadAllRssSearchHistory(query: String? = null): List<ReadHistoryRepository.RssSearchReadingHistory> {
        val histories = mutableListOf<ReadHistoryRepository.RssSearchReadingHistory>()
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

    private fun loadAllRssCatalogHistory(query: String? = null): List<ReadHistoryRepository.RssCatalogReadingHistory> {
        val histories = mutableListOf<ReadHistoryRepository.RssCatalogReadingHistory>()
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

    private fun loadLatestRssCatalogHistory(query: String? = null): List<ReadHistoryRepository.AnyReadingHistory> {
        return (loadAllRssSearchHistory(query) + loadAllRssCatalogHistory(query)).latestByCatalogKey()
    }

    private fun List<ReadHistoryRepository.AnyReadingHistory>.latestByCatalogKey(): List<ReadHistoryRepository.AnyReadingHistory> {
        return groupBy { history ->
            when (history) {
                is ReadHistoryRepository.TagMangaReadingHistory -> "tag:${history.tagId.value}"
                is ReadHistoryRepository.TagCatalogReadingHistory -> "tag:${history.tagId.value}"
                is ReadHistoryRepository.RssSearchReadingHistory -> "rss:${history.subscriptionId}"
                is ReadHistoryRepository.RssCatalogReadingHistory -> "rss:${history.subscriptionId}"
                else -> "other:${history.lastVisitTime}"
            }
        }.values
            .mapNotNull { it.maxByOrNull(ReadHistoryRepository.AnyReadingHistory::lastVisitTime) }
            .sortedByDescending { it.lastVisitTime }
    }
}
