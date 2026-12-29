package me.thenano.yamibo.yamibo_app.thread.reader.components.thread

import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.PlatformContext
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.model.Poll
import me.thenano.yamibo.yamibo_app.repository.thread.hasRatings
import me.thenano.yamibo.yamibo_app.repository.thread.isReadable
import me.thenano.yamibo.yamibo_app.repository.thread.isReaderFile
import kotlin.time.TimeSource
import me.thenano.yamibo.yamibo_app.thread.reader.PreparedReaderBody
import me.thenano.yamibo.yamibo_app.thread.reader.footerSectionAnchor
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.PostFooterRenderOptions
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.PostFooterSection
import me.thenano.yamibo.yamibo_app.thread.reader.debug.debugPerfLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlBlock
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlParser
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.applyFirstLineIndent
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.firstLineIndentPlaceholders
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.htmlTextLineHeight
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.normalizeHtmlBlocks
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.sliceParagraphStartOffsets
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.tableCellHorizontalPadding
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.tableCellVerticalPadding
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.tableColumnWidths
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.tableFontSize
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.tableVerticalPadding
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
    val tableTextStyle: TextStyle = TextStyle.Default,
)

internal expect fun createReaderWorkerFontResolver(context: PlatformContext): FontFamily.Resolver?

/** The foreground and the opening pass must measure exactly the same text at the same width. */
internal class SinglePageBodyPlanner(
    private val generation: SinglePagePlanningGenerationKey,
    private val measurer: TextMeasurer,
    private val density: Density,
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
    private val style = TextStyle(fontSize = generation.fontSize.sp)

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
            style = style.copy(
                textAlign = block.textAlign,
                lineHeight = htmlTextLineHeight(
                    generation.fontSize.toFloat(),
                    generation.lineSpacing,
                    text,
                    hasRuby = block.rubies.any { it.start < end && it.end > start },
                ),
            ),
            constraints = constraints,
        ).size.height
        return (height * 104 + 99) / 100 + extraHeight
    }

    /** Measure the tallest cell in each row at the same width as the paged post body. */
    private fun tableRowHeights(table: HtmlBlock.Table): IntArray = with(density) {
        val available = width - 2 * 16.dp.roundToPx() // PostRenderer side padding
        val widths = tableColumnWidths(table, generation.fontSize, available)
        val fontSize = tableFontSize(generation.fontSize)
        val horizontal = 2 * tableCellHorizontalPadding.roundToPx()
        val vertical = 2 * tableCellVerticalPadding.roundToPx()
        IntArray(table.rows.size) { index ->
            workerContext?.ensureActive()
            val row = table.rows[index]
            var tallest = 0
            row.cells.forEachIndexed { column, cell ->
                val cellHeight = cell.blocks.sumOf { block ->
                    if (block !is HtmlBlock.Text) return@sumOf estimatedLineHeightPx * 2
                    val text = block.annotatedString
                    measurer.measure(
                        text = text,
                        style = generation.tableTextStyle.copy(
                            fontSize = fontSize.sp,
                            fontWeight = if (cell.isHeader || row.isHeader) FontWeight.Bold else generation.tableTextStyle.fontWeight,
                            lineHeight = htmlTextLineHeight(
                                fontSize.toFloat(), generation.lineSpacing, text, block.rubies.isNotEmpty(),
                            ),
                        ),
                        constraints = Constraints(maxWidth = (widths[column] - horizontal).coerceAtLeast(1)),
                    ).size.height
                }
                tallest = maxOf(tallest, cellHeight)
            }
            tallest + vertical
        }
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
            tableRowHeightsFor = ::tableRowHeights,
            tablePaddingPx = with(density) { 2 * tableVerticalPadding.roundToPx() },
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
            // Quotes and dividers also have fixed geometry. A nested image still needs preflight.
            blocks.isNotEmpty() && blocks.none { it.singlePageImageUrls().any() }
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
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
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
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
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

internal enum class ReaderEntryKind {
    WholePost,
    SegmentedHeader,
    SegmentedBodyWithHeader,
    SegmentedBodyWithHeaderAndFooter,
    SegmentedBodyWithFooter,
    SegmentedBody,
    SegmentedFooter,
    RegularTagBanner,
    NovelTagBanner,
    NovelCommentBanner,
    Separator,
}

internal fun ReaderEntryKind.isSegmentedBodyLike(): Boolean =
    this == ReaderEntryKind.SegmentedBodyWithHeader ||
        this == ReaderEntryKind.SegmentedBodyWithHeaderAndFooter ||
        this == ReaderEntryKind.SegmentedBodyWithFooter ||
        this == ReaderEntryKind.SegmentedBody

internal const val SCROLL_POST_BODY = "scroll-post-body"
internal const val SCROLL_POST_FOOTER = "footer-scroll-section"

internal data class ReaderListEntry(
    val key: String,
    val contentType: String,
    val kind: ReaderEntryKind,
    val post: Post,
    val postIndex: Int,
    val bodyBlocks: List<HtmlBlock> = emptyList(),
    val anchorBlockId: String? = null,
    val anchorBlockType: String? = null,
    val imageSource: String? = null,
    val imageOccurrence: Int? = null,
    val footerRenderOptions: PostFooterRenderOptions = PostFooterRenderOptions(),
) {
    val separateHeavyFooter: Boolean
        get() = anchorBlockId == SCROLL_POST_BODY || anchorBlockId == SCROLL_POST_FOOTER
    val isScrollAnchor: Boolean
        get() = kind == ReaderEntryKind.WholePost || anchorBlockId == SCROLL_POST_FOOTER ||
            kind == ReaderEntryKind.SegmentedBodyWithHeader ||
            kind == ReaderEntryKind.SegmentedBodyWithHeaderAndFooter ||
            kind == ReaderEntryKind.SegmentedBodyWithFooter ||
            kind == ReaderEntryKind.SegmentedBody
}

internal data class ThreadReaderSinglePageEntry(
    val sourceEntryIndex: Int,
    val sourceEntry: ReaderListEntry,
    val page: ThreadReaderPlannedPage,
    val renderEntry: ReaderListEntry,
    private val bodyStableId: String? = null,
) {
    fun stablePageId(): String = bodyStableId ?: page.semanticStableId()
}

internal data class ThreadReaderSinglePageLayoutResult(
    val entries: List<ThreadReaderSinglePageEntry>,
    val footerMeasurementSpecs: List<SinglePageFooterMeasurementSpec>,
)

private fun Post.singlePageFooterSections(includeNavigation: Boolean, hasPoll: Boolean): Set<PostFooterSection> =
    buildSet {
        if ("pstatus" in contentHtml) add(PostFooterSection.Metadata)
        if (includeNavigation) add(PostFooterSection.Navigation)
        if (!isReadable()) return@buildSet
        if (hasPoll) add(PostFooterSection.Poll)
        if (rateBlock.hasRatings()) add(PostFooterSection.Rates)
        if (comments.isNotEmpty()) add(PostFooterSection.Comments)
        if (attachments.any { it.isReaderFile() }) add(PostFooterSection.Attachments)
        if (permissions.canReply || permissions.canComment || permissions.canRate) add(PostFooterSection.Actions)
    }

private data class SinglePageFooterUnit(
    val sections: Set<PostFooterSection>,
    val renderOptions: PostFooterRenderOptions = PostFooterRenderOptions(),
    val measuredUnit: ThreadReaderMeasuredUnit,
    val measurementKey: String,
)

internal data class SinglePageFooterMeasurementSpec(
    val key: String,
    val post: Post,
    val sections: Set<PostFooterSection>,
    val renderOptions: PostFooterRenderOptions,
    val showTagAction: Boolean,
    val showCommentReaderAction: Boolean,
)

// Navigation banners and the actions row have no post-specific content in the measure host.
internal data class StaticFooterLayout(val actions: Boolean, val tag: Boolean, val comments: Boolean)

internal fun SinglePageFooterMeasurementSpec.staticLayout(): StaticFooterLayout? {
    if (sections.any { it != PostFooterSection.Navigation && it != PostFooterSection.Actions }) return null
    val navigation = PostFooterSection.Navigation in sections
    return StaticFooterLayout(
        actions = PostFooterSection.Actions in sections,
        tag = navigation && showTagAction,
        comments = navigation && showCommentReaderAction,
    )
}

private fun List<SinglePageFooterUnit>.combineFooterRenderOptions(): PostFooterRenderOptions {
    val rateRanges = mapNotNull { it.renderOptions.rateRange }
    val commentRanges = mapNotNull { it.renderOptions.commentRange }
    return PostFooterRenderOptions(
        rateRange = rateRanges.takeIf { it.isNotEmpty() }?.let { ranges ->
            ranges.minOf { it.first }..ranges.maxOf { it.last }
        },
        commentRange = commentRanges.takeIf { it.isNotEmpty() }?.let { ranges ->
            ranges.minOf { it.first }..ranges.maxOf { it.last }
        },
    )
}

private fun Post.singlePageMeasuredFooterUnits(
    sections: Set<PostFooterSection>,
    lineHeightPx: Int,
    maxPageHeightPx: Int,
    measurementKeyPrefix: String,
    measuredHeightFor: (String) -> Int? = { null },
): List<SinglePageFooterUnit> {
    val line = lineHeightPx.coerceAtLeast(1)
    val maxHeight = maxPageHeightPx.coerceAtLeast(line)
    val units = mutableListOf<SinglePageFooterUnit>()

    fun addUnit(
        id: String,
        kind: ThreadReaderMeasuredUnitKind,
        unitSections: Set<PostFooterSection>,
        heightPx: Int,
        renderOptions: PostFooterRenderOptions = PostFooterRenderOptions(),
    ) {
        val measurementKey = "$measurementKeyPrefix|$id"
        units += SinglePageFooterUnit(
            sections = unitSections,
            renderOptions = renderOptions,
            measurementKey = measurementKey,
            measuredUnit = ThreadReaderMeasuredUnit(
                id = id,
                kind = kind,
                heightPx = (measuredHeightFor(measurementKey) ?: heightPx).coerceAtLeast(line),
                blockId = "footer-$id",
            ),
        )
    }

    if (PostFooterSection.Metadata in sections) {
        addUnit("metadata", ThreadReaderMeasuredUnitKind.Metadata, setOf(PostFooterSection.Metadata), line * 3)
    }
    if (PostFooterSection.Navigation in sections) {
        addUnit(
            "navigation",
            ThreadReaderMeasuredUnitKind.NavigationBanner,
            setOf(PostFooterSection.Navigation),
            line * 4
        )
    }
    if (PostFooterSection.Poll in sections) {
        addUnit(
            "poll",
            ThreadReaderMeasuredUnitKind.Poll,
            setOf(PostFooterSection.Poll),
            (line * 8).coerceAtMost(maxHeight)
        )
    }
    if (PostFooterSection.Rates in sections) {
        val headerHeight = line * 4
        if (rateBlock.rates.isEmpty()) {
            addUnit("rates", ThreadReaderMeasuredUnitKind.RatingRows, setOf(PostFooterSection.Rates), headerHeight)
        }
        val rateRowHeight = line * 2
        val rowsPerUnit = ((maxHeight - headerHeight).coerceAtLeast(rateRowHeight) / rateRowHeight).coerceAtLeast(1)
        rateBlock.rates.indices.chunked(rowsPerUnit).forEachIndexed { chunkIndex, rows ->
            val range = rows.first()..rows.last()
            addUnit(
                id = "rates-$chunkIndex-${range.first}-${range.last}",
                kind = ThreadReaderMeasuredUnitKind.RatingRows,
                unitSections = setOf(PostFooterSection.Rates),
                heightPx = headerHeight + rateRowHeight * rows.size,
                renderOptions = PostFooterRenderOptions(rateRange = range),
            )
        }
    }
    if (PostFooterSection.Comments in sections && comments.isNotEmpty()) {
        val headerHeight = line * 3
        val commentRowHeight = line * 4
        val rowsPerUnit =
            ((maxHeight - headerHeight).coerceAtLeast(commentRowHeight) / commentRowHeight).coerceAtLeast(1)
        comments.indices.chunked(rowsPerUnit).forEachIndexed { chunkIndex, rows ->
            val range = rows.first()..rows.last()
            addUnit(
                id = "comments-$chunkIndex-${range.first}-${range.last}",
                kind = ThreadReaderMeasuredUnitKind.CommentRows,
                unitSections = setOf(PostFooterSection.Comments),
                heightPx = headerHeight + commentRowHeight * rows.size,
                renderOptions = PostFooterRenderOptions(commentRange = range),
            )
        }
    }
    if (PostFooterSection.Attachments in sections) {
        addUnit(
            "attachments",
            ThreadReaderMeasuredUnitKind.AttachmentRows,
            setOf(PostFooterSection.Attachments),
            line * (attachments.count { it.isReaderFile() }.coerceAtMost(4) * 2 + 2)
        )
    }
    if (PostFooterSection.Actions in sections) {
        addUnit("actions", ThreadReaderMeasuredUnitKind.ActionRow, setOf(PostFooterSection.Actions), line * 3)
    }
    return units
}

private fun singlePageFooterMeasurementKeyPrefix(
    postId: Long,
    sections: Set<PostFooterSection>,
    viewportWidthPx: Int,
    contentWidthFraction: Float,
    fontSize: Int,
    lineSpacing: Float,
    readerFontId: String,
    convertedContentVersion: Int,
): String =
    buildString {
        append("footer")
        append("|post=").append(postId)
        append("|sections=").append(sections.sortedBy { it.ordinal }.joinToString(",") { it.name })
        append("|width=").append(viewportWidthPx)
        append("|contentWidth=").append((contentWidthFraction * 1000).toInt())
        append("|fontSize=").append(fontSize)
        append("|lineSpacing=").append((lineSpacing * 1000).toInt())
        append("|font=").append(readerFontId)
        append("|content=").append(convertedContentVersion)
    }

internal fun Post.hasSinglePageTagNavigation(
    postPage: Int,
    isNovelThread: Boolean,
    showRegularFirstPostTagBanner: Boolean,
    showNovelFirstPostTagBanner: Boolean,
): Boolean =
    isFirst &&
        postPage == 1 &&
        (showRegularFirstPostTagBanner || (isNovelThread && showNovelFirstPostTagBanner))

internal fun hasSinglePageCommentNavigation(isNovelThread: Boolean): Boolean = isNovelThread

private fun ReaderListEntry.toSinglePageRenderEntry(body: SinglePagePlannedBody): ReaderListEntry = copy(
    key = "$key-single-${body.stableId}",
    contentType = "$contentType-single",
    bodyBlocks = if (body.page.slices.isEmpty()) bodyBlocks else body.slicedBlocks,
    anchorBlockId = body.page.anchorRange.blockId ?: anchorBlockId,
)

/** Build a complete layout before the screen decides whether its measurements can be committed. */
internal fun ThreadReaderSinglePagePlanningCache.planLayout(
    generation: SinglePagePlanningGenerationKey,
    textMeasurer: TextMeasurer,
    density: Density,
    readerEntries: List<ReaderListEntry>,
    preparedBodies: Map<Long, PreparedReaderBody>,
    poll: Poll?,
    lastPostIndex: Int,
    pageByPid: Map<Long, Int>,
    initialPage: Int,
    convertedContentVersion: Int,
    activeImageGeometrySnapshot: Map<String, Float>,
    singlePageMeasuredHeightCache: Map<String, Int>,
    singlePagePlanningMetrics: ThreadReaderPlanningMetrics?,
): ThreadReaderSinglePageLayoutResult {
    val planningStarted = if (singlePagePlanningMetrics != null) TimeSource.Monotonic.markNow() else null
    val viewportHeightPx = generation.readableHeightPx
    val pageVerticalPaddingPx = generation.verticalPaddingPx
    val generationReplaced = ensureGeneration(generation)
    val bodyPlanner = SinglePageBodyPlanner(generation, textMeasurer, density)
    if (generationReplaced) {
        debugPerfLog { "single_page_planning_generation|replaced=true" }
    }
    val packedPostIds = mutableSetOf<Long>()
    val footerMeasurementSpecs = mutableListOf<SinglePageFooterMeasurementSpec>()
    val entries = buildList {
        readerEntries.forEachIndexed { sourceIndex, entry ->
            val eligible = when (entry.kind) {
                ReaderEntryKind.WholePost,
                ReaderEntryKind.SegmentedHeader,
                ReaderEntryKind.SegmentedBodyWithHeader,
                ReaderEntryKind.SegmentedBodyWithHeaderAndFooter,
                ReaderEntryKind.SegmentedBodyWithFooter,
                ReaderEntryKind.SegmentedBody,
                ReaderEntryKind.SegmentedFooter -> true

                ReaderEntryKind.RegularTagBanner,
                ReaderEntryKind.NovelTagBanner,
                ReaderEntryKind.NovelCommentBanner,
                ReaderEntryKind.Separator -> false
            }
            if (!eligible) return@forEachIndexed

            val postId = entry.post.pid.value.toLong()
            if (!packedPostIds.add(postId)) return@forEachIndexed

            val convertedContent = preparedBodies.getValue(postId).displayHtml
            val remainingPosts = lastPostIndex - entry.postIndex
            val normalizedBody = normalizedBody(
                key = SinglePageNormalizedBlocksKey(postId, convertedContent),
                metrics = singlePagePlanningMetrics,
                remainingPosts = remainingPosts,
            ) {
                normalizeHtmlBlocks(HtmlParser.parseHtml(convertedContent))
            }
            val renderBlocks = normalizedBody.blocks
            val imageGeometry = if (activeImageGeometrySnapshot.isEmpty()) emptyList() else {
                normalizedBody.imageUrls.mapNotNull { url ->
                    activeImageGeometrySnapshot[url]?.let { ratio -> url to ratio }
                }
            }
            val plannedPages = postPlan(
                key = SinglePagePostPlanKey(
                    postId = postId,
                    convertedContent = convertedContent,
                    emptyContentAnchorBlockId = if (renderBlocks.isEmpty()) entry.anchorBlockId else null,
                    imageGeometry = imageGeometry,
                ),
                blocks = renderBlocks,
                metrics = singlePagePlanningMetrics,
                remainingPosts = remainingPosts,
            ) {
                if (renderBlocks.isEmpty()) {
                    listOf(
                        ThreadReaderPlannedPage(
                            postId = postId,
                            pageIndexInPost = 0,
                            totalPagesInPost = 1,
                            estimatedHeightPx = viewportHeightPx,
                            anchorRange = ThreadReaderAnchorRange(postId, entry.anchorBlockId, null, null),
                            slices = emptyList(),
                        )
                    )
                } else {
                    bodyPlanner.plan(postId, renderBlocks, activeImageGeometrySnapshot, singlePagePlanningMetrics)
                }
            }
            val postPage = pageByPid[postId] ?: initialPage
            val showTagAction = entry.post.hasSinglePageTagNavigation(
                postPage = postPage,
                isNovelThread = generation.isNovelThread,
                showRegularFirstPostTagBanner = generation.showRegularFirstPostTagBanner,
                showNovelFirstPostTagBanner = generation.showNovelFirstPostTagBanner,
            )
            val showCommentReaderAction = hasSinglePageCommentNavigation(generation.isNovelThread)
            val includeNavigation = showTagAction || showCommentReaderAction
            val maxPageHeightPx = (viewportHeightPx - pageVerticalPaddingPx).coerceAtLeast(1)
            val inlineFooterMeasuredHeightPx: Int?
            val sections = entry.post.singlePageFooterSections(includeNavigation, entry.post.isFirst && poll != null)
            val footerUnits = if (plannedPages.size > 1 || sections.any { it != PostFooterSection.Actions }) {
                val measurementKeyPrefix = singlePageFooterMeasurementKeyPrefix(
                    postId = postId,
                    sections = sections,
                    viewportWidthPx = generation.viewportWidthPx,
                    contentWidthFraction = generation.contentWidthFraction,
                    fontSize = generation.fontSize,
                    lineSpacing = generation.lineSpacing,
                    readerFontId = generation.readerFontId,
                    convertedContentVersion = if (PostFooterSection.Poll in sections) {
                        31 * convertedContentVersion + poll.hashCode()
                    } else convertedContentVersion,
                )
                val units = entry.post.singlePageMeasuredFooterUnits(
                    sections = sections,
                    lineHeightPx = bodyPlanner.estimatedLineHeightPx,
                    maxPageHeightPx = maxPageHeightPx,
                    measurementKeyPrefix = measurementKeyPrefix,
                    measuredHeightFor = { key -> singlePageMeasuredHeightCache[key] },
                )
                val combinedMeasurementKey = "$measurementKeyPrefix|combined"
                footerMeasurementSpecs += SinglePageFooterMeasurementSpec(
                    key = combinedMeasurementKey,
                    post = entry.post,
                    sections = sections,
                    renderOptions = units.combineFooterRenderOptions(),
                    showTagAction = showTagAction,
                    showCommentReaderAction = showCommentReaderAction,
                )
                inlineFooterMeasuredHeightPx = singlePageMeasuredHeightCache[combinedMeasurementKey]
                units
            } else {
                inlineFooterMeasuredHeightPx = null
                emptyList()
            }
            footerUnits.forEach { unit ->
                footerMeasurementSpecs += SinglePageFooterMeasurementSpec(
                    key = unit.measurementKey,
                    post = entry.post,
                    sections = unit.sections,
                    renderOptions = unit.renderOptions,
                    showTagAction = showTagAction,
                    showCommentReaderAction = showCommentReaderAction,
                )
            }
            val inlineFooterUnits = footerUnits.takeIf { units ->
                plannedPages.isNotEmpty() &&
                    units.isNotEmpty() &&
                    shouldInlineFooterOnFinalPage(
                        lastPageEstimatedHeightPx = plannedPages.last().page.estimatedHeightPx,
                        footerEstimatedHeightPx = inlineFooterMeasuredHeightPx
                            ?: units.sumOf { it.measuredUnit.heightPx },
                        viewportHeightPx = viewportHeightPx,
                        verticalPaddingPx = pageVerticalPaddingPx,
                    )
            }
            val standaloneFooterPackingResult = if (inlineFooterUnits == null) {
                packMeasuredThreadReaderUnitsResult(
                    units = footerUnits.map { it.measuredUnit },
                    viewportHeightPx = viewportHeightPx,
                    verticalPaddingPx = pageVerticalPaddingPx,
                )
            } else {
                ThreadReaderMeasuredPackingResult(pages = emptyList(), rejectedUnits = emptyList())
            }
            if (standaloneFooterPackingResult.hasOverflow) {
                debugPerfLog {
                    "single_page_measured_reject|post=$postId|max=$maxPageHeightPx|units=${
                        standaloneFooterPackingResult.rejectedUnits.joinToString(",") { "${it.id}:${it.kind}:${it.heightPx}" }
                    }"
                }
            }
            val standaloneFooterPages = standaloneFooterPackingResult.pages
            val footerUnitById = footerUnits.associateBy { it.measuredUnit.id }
            val totalSinglePagesForEntry = plannedPages.size + standaloneFooterPages.size
            plannedPages.forEach { body ->
                val rawPage = body.page
                val page = if (rawPage.totalPagesInPost == totalSinglePagesForEntry) rawPage
                else rawPage.copy(totalPagesInPost = totalSinglePagesForEntry)
                val isFirstBodyPage = rawPage.pageIndexInPost == 0
                val includesInlineFooter = inlineFooterUnits != null &&
                    rawPage.pageIndexInPost == plannedPages.lastIndex
                val sourceEntry = when {
                    renderBlocks.isNotEmpty() -> entry.copy(
                        key = "post-$postId-single-packed",
                        kind = when {
                            isFirstBodyPage && includesInlineFooter -> ReaderEntryKind.SegmentedBodyWithHeaderAndFooter
                            isFirstBodyPage -> ReaderEntryKind.SegmentedBodyWithHeader
                            includesInlineFooter -> ReaderEntryKind.SegmentedBodyWithFooter
                            else -> ReaderEntryKind.SegmentedBody
                        },
                        contentType = when {
                            isFirstBodyPage && includesInlineFooter -> "thread_post_single_body_header_footer"
                            isFirstBodyPage -> "thread_post_single_body_header"
                            includesInlineFooter -> "thread_post_single_body_footer"
                            else -> "thread_post_single_body"
                        },
                        bodyBlocks = renderBlocks,
                        anchorBlockId = page.anchorRange.blockId,
                        anchorBlockType = inlineFooterUnits
                            ?.takeIf { includesInlineFooter }
                            ?.flatMap { it.sections }
                            ?.toSet()
                            ?.let(::footerSectionAnchor)
                            ?: "Mixed",
                        footerRenderOptions = inlineFooterUnits
                            ?.takeIf { includesInlineFooter }
                            ?.combineFooterRenderOptions()
                            ?: PostFooterRenderOptions(),
                    )

                    else -> entry
                }
                add(
                    ThreadReaderSinglePageEntry(
                        sourceEntryIndex = sourceIndex,
                        sourceEntry = entry,
                        page = page,
                        renderEntry = sourceEntry.toSinglePageRenderEntry(body),
                        bodyStableId = body.stableId,
                    )
                )
            }
            standaloneFooterPages.forEachIndexed { footerIndex, footerPagePlan ->
                val units = footerPagePlan.units.mapNotNull { footerUnitById[it.id] }
                val sections = units.flatMap { it.sections }.toSet()
                val sectionAnchor = footerSectionAnchor(sections)
                val sectionKey = units.joinToString("-") { it.measuredUnit.id }
                val footerPage = ThreadReaderPlannedPage(
                    postId = postId,
                    pageIndexInPost = plannedPages.size + footerIndex,
                    totalPagesInPost = totalSinglePagesForEntry,
                    estimatedHeightPx = footerPagePlan.estimatedHeightPx,
                    anchorRange = ThreadReaderAnchorRange(postId, "footer-$sectionKey", null, null),
                    slices = emptyList(),
                )
                val footerEntry = entry.copy(
                    key = "${entry.key}-single-footer-$sectionKey",
                    contentType = "thread_post_single_footer_group",
                    kind = ReaderEntryKind.SegmentedFooter,
                    bodyBlocks = emptyList(),
                    anchorBlockId = "footer-$sectionKey",
                    anchorBlockType = sectionAnchor,
                    footerRenderOptions = units.combineFooterRenderOptions(),
                )
                add(
                    ThreadReaderSinglePageEntry(
                        sourceEntryIndex = sourceIndex,
                        sourceEntry = entry,
                        page = footerPage,
                        renderEntry = footerEntry,
                    )
                )
            }
        }
    }
    val result = ThreadReaderSinglePageLayoutResult(
        entries = entries,
        footerMeasurementSpecs = footerMeasurementSpecs.distinctBy { it.key },
    )
    singlePagePlanningMetrics?.snapshot()?.let { snapshot ->
        debugPerfLog {
            "single_page_planning|strategy=${if (generation.paginationStrategy == ThreadReaderPaginationStrategy.Reference) "reference" else "optimized"}" +
                "|durationMs=${planningStarted?.elapsedNow()?.inWholeMilliseconds ?: 0}" +
                "|normalizedBuilds=${snapshot.normalizedBlockBuilds}" +
                "|normalizedHits=${snapshot.normalizedBlockCacheHits}" +
                "|safeBreaks=${snapshot.safeBreakPreparations}" +
                "|candidateLists=${snapshot.candidateMaterializations}" +
                "|textProbes=${snapshot.textHeightProbes}" +
                "|textProbeHits=${snapshot.textHeightProbeCacheHits}" +
                "|postPlans=${snapshot.postPlanBuilds}" +
                "|postPlanHits=${snapshot.postPlanCacheHits}" +
                "|entries=${result.entries.size}"
        }
    }
    return result
}
