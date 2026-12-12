package me.thenano.yamibo.yamibo_app.thread.reader.components.thread

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.PlatformContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlBlock
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlParser
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.applyFirstLineIndent
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.firstLineIndentPlaceholders
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.normalizeHtmlBlocks
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.sliceParagraphStartOffsets
import me.thenano.yamibo.yamibo_app.util.normalizeImageUrl
import kotlin.coroutines.CoroutineContext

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

internal expect fun createReaderWorkerFontResolver(context: PlatformContext): FontFamily.Resolver?

/** The foreground and the opening pass must measure exactly the same text at the same width. */
internal class SinglePageBodyPlanner(
    private val generation: SinglePagePlanningGenerationKey,
    private val measurer: TextMeasurer,
    density: Density,
    private val segmenter: TextBoundarySegmenter = ThreadReaderTextBoundaries.defaultSegmenter,
    private val workerContext: CoroutineContext? = null,
) {
    val estimatedLineHeightPx =
        (generation.fontSize * generation.lineSpacing * generation.density * 1.52f).toInt().coerceAtLeast(28)
    private val fontSizeScale = (16f / generation.fontSize.toFloat().coerceAtLeast(1f)).coerceIn(0.6f, 1.25f)
    private val charsPerLine = (26 * generation.contentWidthFraction * fontSizeScale).toInt().coerceAtLeast(10)
    private val width = (generation.viewportWidthPx * generation.contentWidthFraction).toInt().coerceAtLeast(1)
    private val constraints = Constraints(maxWidth = width)
    private val extraHeight = with(density) { 8.dp.roundToPx() }
    private val style = TextStyle(
        fontSize = generation.fontSize.sp,
        lineHeight = (generation.fontSize * generation.lineSpacing).sp,
    )

    private fun textHeight(block: HtmlBlock.Text, start: Int, end: Int): Int {
        workerContext?.ensureActive()
        val slice = block.annotatedString.subSequence(start, end)
        val text = if (generation.firstLineIndent) {
            applyFirstLineIndent(
                block.copy(
                    annotatedString = slice,
                    paragraphStartOffsets = block.paragraphStartOffsets.sliceParagraphStartOffsets(start, end),
                    rubies = emptyList(),
                ),
                enabled = true,
                indentChars = generation.firstLineIndentChars,
            ).annotatedString
        } else {
            slice
        }
        val height = measurer.measure(
            text = text,
            placeholders = firstLineIndentPlaceholders(text),
            style = style.copy(textAlign = block.textAlign),
            constraints = constraints,
        ).size.height
        return (height * 104 + 99) / 100 + extraHeight
    }

    fun plan(
        postId: Long,
        blocks: List<HtmlBlock>,
        imageGeometry: Map<String, Float> = emptyMap(),
        metrics: ThreadReaderPlanningMetrics? = null,
    ): List<ThreadReaderPlannedPage> = planFixedHeightReaderPages(
        input = ThreadReaderPaginationInput(
            postId = postId,
            blocks = blocks,
            viewportHeightPx = generation.readableHeightPx,
            estimatedCharsPerLine = charsPerLine,
            estimatedLineHeightPx = estimatedLineHeightPx,
            verticalPaddingPx = generation.verticalPaddingPx,
            contentWidthPx = width,
            imageHeightToWidthRatioFor = { imageGeometry[normalizeImageUrl(it.url)] },
            textHeightFor = ::textHeight,
        ),
        segmenter = segmenter,
        strategy = generation.paginationStrategy,
        metrics = metrics,
    )
}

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

    operator fun contains(key: K): Boolean = values.containsKey(key)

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
        // Forum metadata can arrive after text preflight. Banners only affect footer packing,
        // which is recalculated separately and is never stored in postPlans.
        val unchangedBody = generationKey?.copy(
            showRegularFirstPostTagBanner = key.showRegularFirstPostTagBanner,
            showNovelFirstPostTagBanner = key.showNovelFirstPostTagBanner,
        ) == key
        generationKey = key
        if (!unchangedBody) postPlans.clear()
        return true
    }

    /**
     * Plan only text whose geometry is already final. Each worker owns its measurer and
     * segmenter. No composition state or screen cache is touched until we return to the UI.
     */
    suspend fun prepareOpeningText(
        context: PlatformContext,
        density: Density,
        textMeasurer: TextMeasurer,
        bodies: Map<SinglePageNormalizedBlocksKey, List<HtmlBlock>>,
    ) {
        val generation = generationKey ?: return
        if (generation.viewportWidthPx <= 0 || generation.readableHeightPx <= 1 ||
            generation.textMeasurerIdentity != textMeasurer.hashCode() ||
            generation.paginationStrategy != ThreadReaderPaginationStrategy.Optimized
        ) return
        val textPosts = bodies.entries.filter { (_, blocks) ->
            blocks.isNotEmpty() && blocks.all { it is HtmlBlock.Text }
        }
        if (textPosts.isEmpty()) return
        val plans = try {
            val resolver = createReaderWorkerFontResolver(context) ?: return
            // Android text layout contends on shared resources. Use a single worker per opening.
            withContext(Dispatchers.Default) {
                val planner = SinglePageBodyPlanner(
                    generation = generation,
                    // planFixedHeightReaderPages already memoizes each exact probe for one post.
                    measurer = TextMeasurer(
                        resolver, density, LayoutDirection.valueOf(generation.layoutDirection), cacheSize = 0,
                    ),
                    density = density,
                    segmenter = createPlatformTextBoundarySegmenter(UnicodeFallbackTextBoundarySegmenter),
                    workerContext = coroutineContext,
                )
                textPosts.map { (source, blocks) ->
                    ensureActive()
                    val key = SinglePagePostPlanKey(source.postId, source.convertedContent, null, emptyList())
                    key to planner.plan(source.postId, blocks)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // A failed preflight must leave the normal renderer in charge of the error.
            return
        }
        if (generationKey != generation) return
        plans.forEach { (key, pages) -> postPlans.put(key, CachedPostPlan(pages, null)) }
    }

    fun seedNormalizedBlocks(blocks: Map<SinglePageNormalizedBlocksKey, List<HtmlBlock>>) {
        blocks.forEach { (key, value) -> normalizedBlocks.put(key, SinglePageNormalizedBody(value)) }
    }

    // Only parsing leaves the UI dispatcher. A visible row can win the race while we parse.
    suspend fun prepareNextBody(key: SinglePageNormalizedBlocksKey) {
        if (key in normalizedBlocks) return
        val blocks = try {
            withContext(Dispatchers.Default) {
                normalizeHtmlBlocks(HtmlParser.parseHtml(key.convertedContent))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return // Speculative work must not change how the foreground handles a failure.
        }
        if (key !in normalizedBlocks) normalizedBlocks.put(key, SinglePageNormalizedBody(blocks))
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
        // Worker plans contain only descriptors. Promote small posts on their first UI use.
        // Long posts keep their compact plan without retaining rendered text in the LRU.
        val cacheSlices = key.convertedContent.length <= MAX_CACHED_SLICED_HTML_CHARS &&
            pages.size <= MAX_CACHED_SLICED_PAGES
        if ((cached == null && remainingPosts < postPlans.maxEntries) || (cached != null && cacheSlices)) {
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
