package me.thenano.yamibo.yamibo_app.thread.reader.components.overlay

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadReadingHistory
import me.thenano.yamibo.yamibo_app.repository.thread.matchesReaderImageSource
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlBlock
import me.thenano.yamibo.yamibo_app.thread.reader.components.thread.*

internal data class ReaderPageProgressEntryRef(
    val key: String,
    val forumPage: Int,
)

internal data class ReaderPageProgressPageSnapshot(
    val forumPage: Int,
    val entryKeys: List<String>,
)

internal data class ReaderPageProgressSlot(
    val listIndex: Int,
    val entryKey: String,
    val forumPage: Int,
    val ordinalInPage: Int,
    val entryCountInPage: Int,
    val firstListIndexInPage: Int,
    val lastListIndexInPage: Int,
    val pageSnapshot: ReaderPageProgressPageSnapshot,
)

internal data class ReaderPageProgressSlots(
    val byListIndex: Map<Int, ReaderPageProgressSlot>,
    val pages: Map<Int, ReaderPageProgressPageSnapshot>,
)

internal data class ReaderPageProgressCursor(
    val forumPage: Int,
    val ordinalInPage: Int,
    val positionInsideEntry: Float,
)

internal data class ReaderPageProgressSample(
    val progress: ReaderPageProgress,
    val cursor: ReaderPageProgressCursor,
    val pageSnapshot: ReaderPageProgressPageSnapshot,
)

internal enum class ReaderPageProgressDirection {
    Forward,
    Backward,
    Idle,
}

internal fun buildReaderPageProgressSlots(
    entries: List<ReaderPageProgressEntryRef>,
): ReaderPageProgressSlots {
    val indexedByPage = linkedMapOf<Int, MutableList<IndexedValue<ReaderPageProgressEntryRef>>>()
    entries.withIndex().forEach { indexed ->
        indexedByPage.getOrPut(indexed.value.forumPage) { mutableListOf() } += indexed
    }

    val pages = indexedByPage.mapValues { (forumPage, indexedEntries) ->
        ReaderPageProgressPageSnapshot(
            forumPage = forumPage,
            entryKeys = indexedEntries.map { it.value.key },
        )
    }
    val slots = buildMap {
        indexedByPage.forEach { (forumPage, indexedEntries) ->
            val snapshot = pages.getValue(forumPage)
            indexedEntries.forEachIndexed { ordinal, indexed ->
                put(
                    indexed.index,
                    ReaderPageProgressSlot(
                        listIndex = indexed.index,
                        entryKey = indexed.value.key,
                        forumPage = forumPage,
                        ordinalInPage = ordinal,
                        entryCountInPage = indexedEntries.size,
                        firstListIndexInPage = indexedEntries.first().index,
                        lastListIndexInPage = indexedEntries.last().index,
                        pageSnapshot = snapshot,
                    ),
                )
            }
        }
    }
    return ReaderPageProgressSlots(byListIndex = slots, pages = pages)
}

internal fun readerPageEntryFraction(
    slot: ReaderPageProgressSlot,
    positionInsideEntry: Float,
): Float = (
    (slot.ordinalInPage + positionInsideEntry.coerceIn(0f, 1f)) /
        slot.entryCountInPage.coerceAtLeast(1).toFloat()
    ).coerceIn(0f, 1f)

internal fun calculateReaderPageProgressSample(
    slots: ReaderPageProgressSlots,
    visibleItems: List<LazyListItemInfo>,
    viewportStart: Int,
    viewportEnd: Int,
    totalPages: Int,
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
): ReaderPageProgressSample? {
    if (viewportEnd <= viewportStart || visibleItems.isEmpty() || slots.byListIndex.isEmpty()) return null

    val viewportCenter = (viewportStart + viewportEnd) / 2
    val startSlot = slots.byListIndex[firstVisibleItemIndex]?.takeIf {
        firstVisibleItemScrollOffset == 0 && it.firstListIndexInPage == firstVisibleItemIndex
    }
    var nearest: LazyListItemInfo? = null
    var nearestDistance = 0
    for (item in visibleItems) {
        if (item.size <= 0 || item.index !in slots.byListIndex) continue
        if (startSlot != null && item.index == startSlot.listIndex) {
            nearest = item
            break
        }
        val distance = when {
            viewportCenter < item.offset -> item.offset - viewportCenter
            viewportCenter > item.offset + item.size -> viewportCenter - (item.offset + item.size)
            else -> 0
        }
        if (nearest == null || distance < nearestDistance) {
            nearest = item
            nearestDistance = distance
        }
    }
    val selected = nearest ?: return null
    val slot = slots.byListIndex.getValue(selected.index)
    val positionInsideEntry = (
        (viewportCenter - selected.offset).toFloat() / selected.size.coerceAtLeast(1).toFloat()
        ).coerceIn(0f, 1f)

    val firstPageListIndex = slot.firstListIndexInPage
    val lastPageListIndex = slot.lastListIndexInPage
    val finalVisibleItem = visibleItems.firstOrNull { it.index == lastPageListIndex }
    val isAtTerminalBoundary = finalVisibleItem != null &&
        finalVisibleItem.size > 0 &&
        finalVisibleItem.offset + finalVisibleItem.size <= viewportEnd
    val isAtInitialBoundary = firstVisibleItemIndex == firstPageListIndex &&
        firstVisibleItemScrollOffset == 0

    val fraction = when {
        isAtInitialBoundary -> 0f
        isAtTerminalBoundary -> 1f
        else -> readerPageEntryFraction(slot, positionInsideEntry)
    }
    return ReaderPageProgressSample(
        progress = ReaderPageProgress(
            page = slot.forumPage,
            totalPages = totalPages,
            fraction = fraction,
        ),
        cursor = ReaderPageProgressCursor(
            forumPage = slot.forumPage,
            ordinalInPage = slot.ordinalInPage,
            positionInsideEntry = positionInsideEntry,
        ),
        pageSnapshot = slot.pageSnapshot,
    )
}

internal class ReaderPageProgressStabilizer {
    private var previous: ReaderPageProgressSample? = null

    fun update(
        sample: ReaderPageProgressSample?,
        direction: ReaderPageProgressDirection,
    ): ReaderPageProgress? {
        if (sample == null) {
            previous = null
            return null
        }
        val old = previous
        val snapshotChanged = old == null ||
            old.pageSnapshot != sample.pageSnapshot ||
            old.progress.page != sample.progress.page
        val movedToEarlierEntry = old != null &&
            sample.cursor.ordinalInPage < old.cursor.ordinalInPage
        // scrollToItem can finish between snapshotFlow samples, so its direction
        // may already be Idle. A measured page start must override old progress.
        val allowDecrease = sample.progress.fraction == 0f ||
            direction == ReaderPageProgressDirection.Backward || movedToEarlierEntry
        val fraction = if (!snapshotChanged && !allowDecrease) {
            maxOf(old.progress.fraction, sample.progress.fraction)
        } else {
            sample.progress.fraction
        }
        val stabilized = if (fraction == sample.progress.fraction) sample else {
            sample.copy(progress = sample.progress.copy(fraction = fraction))
        }
        previous = stabilized
        return stabilized.progress
    }

    fun clear() {
        previous = null
    }
}

/** Prefer a scroll anchor, keeping the first item on equal distances. */
private fun centeredReaderItem(
    layoutInfo: LazyListLayoutInfo,
    entries: List<ReaderListEntry>,
    requireMatchingKey: Boolean,
): LazyListItemInfo? {
    val center = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
    var best: LazyListItemInfo? = null
    var bestDistance = 0
    var hasAnchor = false
    for (item in layoutInfo.visibleItemsInfo) {
        val entry = entries.getOrNull(item.index) ?: continue
        if (requireMatchingKey && entry.key != item.key) continue
        val anchor = entry.isScrollAnchor
        if (hasAnchor && !anchor) continue
        val distance = when {
            center < item.offset -> item.offset - center
            center > item.offset + item.size -> center - (item.offset + item.size)
            else -> 0
        }
        if (best == null || anchor != hasAnchor || distance < bestDistance) {
            best = item
            bestDistance = distance
            hasAnchor = anchor
            if (anchor && distance == 0) break
        }
    }
    return best
}

internal fun centeredReaderEntryIndex(layout: LazyListLayoutInfo, entries: List<ReaderListEntry>): Int? =
    centeredReaderItem(layout, entries, requireMatchingKey = false)?.index

internal data class ReaderHistoryPosition(
    val entry: ReaderListEntry,
    val firstIndex: Int,
    val offset: Int,
    val postRatio: Float?,
    val blockRatio: Float?,
    val blockId: String? = entry.anchorBlockId,
    val viewportHeight: Int? = null,
    val forumPage: Int? = null,
)

internal fun scrollHistoryPosition(
    entries: List<ReaderListEntry>,
    layout: LazyListLayoutInfo,
    firstIndex: Int,
    offset: Int,
): ReaderHistoryPosition? {
    // A reflow may leave the previous frame's keys at the same indices until the next layout.
    val item = centeredReaderItem(layout, entries, requireMatchingKey = true) ?: return null
    val entry = entries[item.index]
    val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
    val ratio = ((center - item.offset).toFloat() / item.size.coerceAtLeast(1)).coerceIn(0f, 1f)
    return ReaderHistoryPosition(
        entry, firstIndex, offset,
        postRatio = ratio.takeIf { entry.kind == ReaderEntryKind.WholePost && !entry.separateHeavyFooter },
        blockRatio = ratio.takeIf { entry.kind.isSegmentedBodyLike() || entry.separateHeavyFooter },
        viewportHeight = layout.viewportEndOffset - layout.viewportStartOffset,
    )
}

internal fun singlePageHistoryPosition(
    pageEntry: ThreadReaderSinglePageEntry,
    singlePageEntries: List<ThreadReaderSinglePageEntry>,
    pageState: ThreadReaderPageProgressState?,
    pageAnchor: ThreadReaderReadingAnchor,
): ReaderHistoryPosition {
    val blockEndOffset = pageAnchor.blockId?.let { blockId ->
        singlePageEntries.asSequence()
            .filter { it.page.postId == pageEntry.page.postId }
            .flatMap { it.page.slices.asSequence() }
            .filterIsInstance<ThreadReaderPageSlice.Text>()
            .filter { it.blockId == blockId }.maxOfOrNull { it.endOffset }
    }
    val blockRatio = if (pageAnchor.textOffset != null && blockEndOffset != null && blockEndOffset > 0) {
        (pageAnchor.textOffset.toFloat() / blockEndOffset.toFloat()).coerceIn(0f, 1f)
    } else {
        pageAnchor.blockRatio
    }
    val postRatio = pageState?.let { current ->
        if (current.currentPostPageCount <= 1) 0f
        else current.currentPostPageIndex.toFloat() / (current.currentPostPageCount - 1).toFloat()
    }
    return ReaderHistoryPosition(
        pageEntry.renderEntry, pageEntry.sourceEntryIndex, 0, postRatio, blockRatio,
        blockId = pageAnchor.blockId ?: pageEntry.renderEntry.anchorBlockId,
        forumPage = pageState?.forumPage,
    )
}

internal sealed interface ReaderRestoreTarget {
    data class Page(val index: Int) : ReaderRestoreTarget
    data class Offset(val index: Int, val offset: Int) : ReaderRestoreTarget
    data class Entry(val index: Int, val ratio: Float?) : ReaderRestoreTarget
    data object Nearest : ReaderRestoreTarget
}

/** Pages of the same post can share a source entry. Find the resolved image in its slices. */
internal fun List<ThreadReaderSinglePageEntry>.pageContainingImage(image: ReaderListEntry): Int {
    val blockId = image.anchorBlockId
    if (blockId.isNullOrBlank()) return -1
    return indexOfFirst { entry ->
        entry.page.postId == image.post.pid.value.toLong() && entry.page.slices.any { it.blockId == blockId }
    }
}

/** Resolve identity and geometry first. Only the screen scrolls or commits a page. */
internal fun readerRestoreTarget(
    savedPosition: ThreadReadingHistory,
    readerEntries: List<ReaderListEntry>,
    entryIndexByPid: Map<Long, Int>,
    singlePageEntries: List<ThreadReaderSinglePageEntry>?,
): ReaderRestoreTarget? {
    if (savedPosition.imageSource != null) {
        val index = readerEntries.indexOfFirst { entry ->
            entry.post.pid == savedPosition.postId && entry.imageOccurrence == savedPosition.imageOccurrence &&
                matchesReaderImageSource((entry.bodyBlocks.singleOrNull() as? HtmlBlock.Image)?.url,
                    entry.imageSource, savedPosition.imageSource)
        }
        if (index >= 0) {
            singlePageEntries?.let { pages ->
                val pageIndex = pages.pageContainingImage(readerEntries[index])
                if (pageIndex >= 0) return ReaderRestoreTarget.Page(pageIndex)
            }
            // Continuous reading records the point inside the image. Image-viewer
            // handoffs carry only its identity and still open at the top.
            val ratio = savedPosition.anchorBlockRatio?.takeIf {
                singlePageEntries == null && savedPosition.anchorBlockType == "Image" &&
                    savedPosition.viewportHeight != null && it.isFinite()
            }
            return ReaderRestoreTarget.Entry(index, ratio)
        }
    }
    if (singlePageEntries != null) {
        val restoredPageIndex = resolvePageIndexForPersistedAnchor(
            pages = singlePageEntries.map { it.page },
            postId = savedPosition.anchorPostId,
            blockId = savedPosition.anchorBlockId,
            blockRatio = savedPosition.anchorBlockRatio,
            postRatio = savedPosition.anchorPostRatio,
        )
        if (restoredPageIndex != null) {
            return ReaderRestoreTarget.Page(restoredPageIndex)
        }
    }
    val savedIndex = savedPosition.firstVisibleItemIndex
    val savedOffset = savedPosition.firstVisibleItemOffset
    if (savedIndex != null && savedIndex in readerEntries.indices &&
        savedPosition.anchorBlockRatio == null && savedPosition.anchorPostRatio == null) {
        val entryAtSavedIndex = readerEntries[savedIndex]
        if (
            entryAtSavedIndex.post.pid.value.toLong() == savedPosition.anchorPostId &&
            (savedPosition.anchorBlockId == null || entryAtSavedIndex.anchorBlockId == savedPosition.anchorBlockId)
        ) {
            return ReaderRestoreTarget.Offset(savedIndex, savedOffset ?: 0)
        }
    }

    if (!savedPosition.anchorBlockId.isNullOrEmpty()) {
        val blockIndex = readerEntries.indexOfFirst { it.post.pid == savedPosition.postId && it.anchorBlockId == savedPosition.anchorBlockId }.takeIf { it >= 0 }
        if (blockIndex != null) {
            return ReaderRestoreTarget.Entry(blockIndex, savedPosition.anchorBlockRatio)
        }
    }

    if (savedPosition.anchorPostId > 0) {
        val postIndex = entryIndexByPid[savedPosition.anchorPostId] ?: -1
        if (postIndex >= 0) {
            val ratio = savedPosition.anchorPostRatio.takeIf { readerEntries[postIndex].kind == ReaderEntryKind.WholePost }
            return ReaderRestoreTarget.Entry(postIndex, ratio)
        } else {
            return ReaderRestoreTarget.Nearest
        }
    }
    return null
}
