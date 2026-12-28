package me.thenano.yamibo.yamibo_app.thread.reader.components.manga

import me.thenano.yamibo.yamibo_app.repository.settings.ReadingMode

/** All positions are source image indices. A spread never includes an image from the next segment. */
internal data class MangaPageLayout(val mode: ReadingMode, val firstPageAlone: Boolean) {
    private val pairingStart = if (firstPageAlone) 1 else 0

    fun first(index: Int, count: Int): Int {
        // Keep chapter separators and neighboring preview slots outside the image range.
        if (!mode.isDoublePage || index !in pairingStart until count) return index
        return index - (index - pairingStart) % 2
    }

    fun pages(index: Int, count: Int): IntRange {
        if (index !in 0 until count) return IntRange.EMPTY
        val start = first(index, count)
        val end = if (mode.isDoublePage && start >= pairingStart) minOf(start + 1, count - 1) else start
        return start..end
    }

    fun turn(index: Int, count: Int, forward: Boolean): Int {
        if (index !in 0 until count) return first(index + if (forward) 1 else -1, count)
        val visible = pages(index, count)
        return if (forward) visible.last + 1 else first(visible.first - 1, count)
    }

    fun imageAt(index: Int, count: Int, rightSide: Boolean): Int {
        val visible = pages(index, count)
        if (visible.isEmpty()) return -1
        return if (rightSide == mode.isRtl) visible.first else visible.last
    }
}

internal fun IntRange.mangaPageLabel(): String = when {
    isEmpty() -> ""
    first == last -> (first + 1).toString()
    else -> "${first + 1}–${last + 1}"
}
