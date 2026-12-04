package me.thenano.yamibo.yamibo_app.thread.reader.components.overlay

import androidx.compose.foundation.lazy.LazyListItemInfo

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
