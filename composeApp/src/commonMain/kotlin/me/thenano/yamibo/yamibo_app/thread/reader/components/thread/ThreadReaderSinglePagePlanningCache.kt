package me.thenano.yamibo.yamibo_app.thread.reader.components.thread

import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlBlock
import me.thenano.yamibo.yamibo_app.util.normalizeImageUrl

internal const val DEFAULT_NORMALIZED_BLOCK_CAPACITY = 64
private const val MAX_CACHED_SLICED_HTML_CHARS = 16_000
private const val MAX_CACHED_SLICED_PAGES = 32

/** All screen-wide inputs that may change single-page geometry or semantic page identity. */
internal data class SinglePagePlanningGenerationKey(
    val viewportWidthPx: Int,
    val readableHeightPx: Int,
    val verticalPaddingPx: Int,
    val density: Float,
    val fontScale: Float,
    val layoutDirection: String,
    val contentWidthFraction: Float,
    val fontSize: Int,
    val lineSpacing: Float,
    val readerFontId: String,
    val textMeasurerIdentity: Int,
    val localeEngineId: String,
    val paginationStrategy: ThreadReaderPaginationStrategy,
    val isNovelThread: Boolean,
    val showRegularFirstPostTagBanner: Boolean,
    val showNovelFirstPostTagBanner: Boolean,
    val firstLineIndent: Boolean = false,
    val firstLineIndentChars: Float = 2f,
)

internal data class SinglePageNormalizedBlocksKey(
    val postId: Long,
    val convertedContent: String,
)

internal data class SinglePagePostPlanKey(
    val postId: Long,
    val convertedContent: String,
    val emptyContentAnchorBlockId: String?,
    val imageGeometry: List<Pair<String, Float>>,
)

internal fun HtmlBlock.singlePageImageUrls(): Sequence<String> = when (this) {
    is HtmlBlock.Image -> sequenceOf(url)
    is HtmlBlock.Quote -> contentBlocks.asSequence().flatMap(HtmlBlock::singlePageImageUrls)
    is HtmlBlock.Collapse -> contentBlocks.asSequence().flatMap(HtmlBlock::singlePageImageUrls)
    is HtmlBlock.Locked -> contentBlocks.asSequence().flatMap(HtmlBlock::singlePageImageUrls)
    is HtmlBlock.Table -> rows.asSequence()
        .flatMap { row -> row.cells.asSequence() }
        .flatMap { cell -> cell.blocks.asSequence() }
        .flatMap(HtmlBlock::singlePageImageUrls)

    else -> emptySequence()
}

internal class SinglePageNormalizedBody(val blocks: List<HtmlBlock>) {
    val imageUrls by lazy(LazyThreadSafetyMode.NONE) {
        blocks.asSequence()
            .flatMap(HtmlBlock::singlePageImageUrls)
            .map(::normalizeImageUrl)
            .distinct()
            .sorted()
            .toList()
    }
}

internal class SinglePagePlannedBody(
    val page: ThreadReaderPlannedPage,
    val stableId: String,
    val slicedBlocks: List<HtmlBlock>,
)

private class CachedPostPlan(
    val pages: List<ThreadReaderPlannedPage>,
    val renderedPages: List<SinglePagePlannedBody>?,
)

internal class BoundedLruCache<K, V>(
    val maxEntries: Int,
) {
    private val values = mutableMapOf<K, V>()
    private val accessOrder = ArrayDeque<K>()

    init {
        require(maxEntries > 0)
    }

    val size: Int get() = values.size

    fun get(key: K): V? {
        val value = values[key] ?: return null
        accessOrder.remove(key)
        accessOrder.addLast(key)
        return value
    }

    fun put(key: K, value: V) {
        if (values.containsKey(key)) accessOrder.remove(key)
        values[key] = value
        accessOrder.addLast(key)
        while (accessOrder.size > maxEntries) {
            values.remove(accessOrder.removeFirst())
        }
    }

    fun clear() {
        values.clear()
        accessOrder.clear()
    }
}

/**
 * ThreadReader-screen-lifetime cache. It contains immutable parsing/planning artifacts only;
 * callers keep UI state, source indexes, painters, callbacks, and repositories outside it.
 */
internal class ThreadReaderSinglePagePlanningCache(
    normalizedBlockCapacity: Int = DEFAULT_NORMALIZED_BLOCK_CAPACITY,
    postPlanCapacity: Int = 64,
) {
    private val normalizedBlocks = BoundedLruCache<SinglePageNormalizedBlocksKey, SinglePageNormalizedBody>(
        normalizedBlockCapacity,
    )
    private val postPlans = BoundedLruCache<SinglePagePostPlanKey, CachedPostPlan>(
        postPlanCapacity,
    )
    private var generationKey: SinglePagePlanningGenerationKey? = null

    internal val normalizedBlockCacheSize: Int get() = normalizedBlocks.size
    internal val postPlanCacheSize: Int get() = postPlans.size
    internal val currentGenerationKey: SinglePagePlanningGenerationKey? get() = generationKey

    /** Only the measured page plans depend on the screen geometry. */
    fun ensureGeneration(key: SinglePagePlanningGenerationKey): Boolean {
        if (generationKey == key) return false
        generationKey = key
        postPlans.clear()
        return true
    }

    fun seedNormalizedBlocks(blocks: Map<SinglePageNormalizedBlocksKey, List<HtmlBlock>>) {
        blocks.forEach { (key, value) -> normalizedBlocks.put(key, SinglePageNormalizedBody(value)) }
    }

    fun normalizedBody(
        key: SinglePageNormalizedBlocksKey,
        metrics: ThreadReaderPlanningMetrics? = null,
        remainingPosts: Int = 0,
        build: () -> List<HtmlBlock>,
    ): SinglePageNormalizedBody {
        normalizedBlocks.get(key)?.let { cached ->
            metrics?.let { it.normalizedBlockCacheHits++ }
            return cached
        }
        metrics?.let { it.normalizedBlockBuilds++ }
        // An ordered pass visits each post once. Earlier misses would evict the
        // reusable tail and then be evicted themselves before the pass ends.
        return SinglePageNormalizedBody(build()).also {
            if (remainingPosts < normalizedBlocks.maxEntries) normalizedBlocks.put(key, it)
        }
    }

    fun postPlan(
        key: SinglePagePostPlanKey,
        blocks: List<HtmlBlock>,
        metrics: ThreadReaderPlanningMetrics? = null,
        remainingPosts: Int = 0,
        build: () -> List<ThreadReaderPlannedPage>,
    ): List<SinglePagePlannedBody> {
        val cached = postPlans.get(key)
        if (cached != null) {
            metrics?.let { it.postPlanCacheHits++ }
            cached.renderedPages?.let { return it }
        }

        val pages = cached?.pages ?: build()
        val slicer = ThreadReaderPageBlockSlicer(blocks)
        val rendered = pages.map { page ->
            SinglePagePlannedBody(page, page.semanticStableId(), slicer.slice(page.slices))
        }
        if (cached == null && remainingPosts < postPlans.maxEntries) {
            // Keep the original compact plan for long posts. Their rendered text
            // lives in the current layout and need not outlive it in the LRU.
            val cacheSlices = key.convertedContent.length <= MAX_CACHED_SLICED_HTML_CHARS &&
                pages.size <= MAX_CACHED_SLICED_PAGES
            postPlans.put(key, CachedPostPlan(pages, rendered.takeIf { cacheSlices }))
        }
        return rendered
    }

    fun clear() {
        generationKey = null
        normalizedBlocks.clear()
        postPlans.clear()
    }
}
