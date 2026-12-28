package me.thenano.yamibo.yamibo_app.thread.reader

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.CachePolicy
import coil3.request.SuccessResult
import coil3.size.Dimension
import io.github.littlesurvival.YamiboForum
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Poll
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.page.ComicChapter
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.payload.CreditScore
import io.github.littlesurvival.dto.value.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import me.thenano.yamibo.yamibo_app.*
import me.thenano.yamibo.yamibo_app.LocalScreenVisibility
import me.thenano.yamibo.yamibo_app.components.feedback.resolvedUrl
import me.thenano.yamibo.yamibo_app.components.systembars.SystemBarsEffect
import me.thenano.yamibo.yamibo_app.components.text.convertReaderHtml
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.tracking.ReadingTimeTracker
import me.thenano.yamibo.yamibo_app.favorite.*
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackDuration
import me.thenano.yamibo.yamibo_app.forum.ReaderModeDialog
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.StatusBarScrollToTop
import me.thenano.yamibo.yamibo_app.profile.settings.ISettingsCategoryScreen
import me.thenano.yamibo.yamibo_app.repository.BookMarkRepository
import me.thenano.yamibo.yamibo_app.repository.ChapterStateRepository
import me.thenano.yamibo.yamibo_app.repository.ChineseConversionRepository
import me.thenano.yamibo.yamibo_app.repository.ContentCoverRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteStoreRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository.ThreadReadingHistory
import me.thenano.yamibo.yamibo_app.repository.chineseconversion.ChineseConversionMode
import me.thenano.yamibo.yamibo_app.repository.contentcover.ThreadCoverResolver
import me.thenano.yamibo.yamibo_app.repository.contentcover.toCoverTargetType
import me.thenano.yamibo.yamibo_app.repository.download.DownloadQueueEntry
import me.thenano.yamibo.yamibo_app.repository.download.DownloadStatus
import me.thenano.yamibo.yamibo_app.repository.download.MissingThreadImage
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkContext
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.repository.settings.ForumReadingMode
import me.thenano.yamibo.yamibo_app.repository.settings.ReaderScrollButtonDisplayMode
import me.thenano.yamibo.yamibo_app.repository.settings.ReaderScrollButtonJumpTarget
import me.thenano.yamibo.yamibo_app.repository.settings.ThreadReaderMode
import me.thenano.yamibo.yamibo_app.repository.thread.TextReaderPageLoader
import me.thenano.yamibo.yamibo_app.repository.thread.hasReaderImageTag
import me.thenano.yamibo.yamibo_app.repository.thread.lastEditedTime
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageSourceId
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageUrl
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageUrls
import me.thenano.yamibo.yamibo_app.repository.thread.readerPoll
import me.thenano.yamibo.yamibo_app.repository.thread.validatedThreadPage
import me.thenano.yamibo.yamibo_app.task.AppTaskKey
import me.thenano.yamibo.yamibo_app.thread.components.hasProgress
import me.thenano.yamibo.yamibo_app.thread.detail.novel.components.ThreadErrorContent
import me.thenano.yamibo.yamibo_app.thread.detail.novel.components.ThreadLoadingSkeleton
import me.thenano.yamibo.yamibo_app.thread.image.*
import me.thenano.yamibo.yamibo_app.thread.reader.components.CatalogBookMarkActionDialog
import me.thenano.yamibo.yamibo_app.thread.reader.components.CommentBanner
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderCatalogPanel
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderDownloadSheet
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderOverlayMenu
import me.thenano.yamibo.yamibo_app.thread.reader.components.novel.NovelReaderSettingsPanel
import me.thenano.yamibo.yamibo_app.thread.reader.components.overlay.*
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.PostFooterSection
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.PostRenderer
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.*
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.rememberPostEditor
import me.thenano.yamibo.yamibo_app.thread.reader.components.tag.ITagListScreen
import me.thenano.yamibo.yamibo_app.thread.reader.components.thread.*
import me.thenano.yamibo.yamibo_app.thread.reader.debug.DebugRecomposeProbe
import me.thenano.yamibo.yamibo_app.thread.reader.debug.debugPerfLog
import me.thenano.yamibo.yamibo_app.thread.reader.debug.isThreadReaderPerfDebugEnabled
import me.thenano.yamibo.yamibo_app.thread.reader.debug.isThreadReaderReferencePlanningEnabled
import me.thenano.yamibo.yamibo_app.util.*
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis
import me.thenano.yamibo.yamibo_app.util.time.epochMillisOrNull
import me.thenano.yamibo.yamibo_app.webview.action.IActionWebView
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

private fun Post.commentTitle() = title.ifEmpty {
    if (floor > 0) i18n("第{}樓", floor) else i18n("（無標題）")
}

internal sealed interface ReaderState {
    data object Loading : ReaderState
    data object Success : ReaderState
    data class Error(val message: String, val retryPage: Int? = null, val forceRefresh: Boolean = false) : ReaderState
}

internal data class PreparedReaderBody(
    val sourceHtml: String,
    val imageUrls: List<String>,
    val displayHtml: String,
    val segments: List<ReaderBodySegment>?,
)

private data class ReaderPostsProjection(
    val mode: ChineseConversionMode?,
    val posts: List<Post>,
    val bodies: Map<Long, PreparedReaderBody>,
    val newlyParsedBlocks: Map<SinglePageNormalizedBlocksKey, List<HtmlBlock>>,
    val postIndexByPid: Map<Long, Int>,
    val pageByPid: Map<Long, Int>,
    val pageIndexBounds: Map<Int, IntRange>,
)

private suspend fun ChineseConversionRepository.projectReaderPosts(
    pages: Map<Int, List<Post>>,
    mode: ChineseConversionMode?,
    previous: Map<Long, PreparedReaderBody>,
    retainNormalizedBlocks: Boolean,
    prepareOpeningSinglePageBodies: Boolean = false,
    openingScrollPostId: Long? = null,
): ReaderPostsProjection {
    val posts = mutableListOf<Post>()
    val bodies = mutableMapOf<Long, PreparedReaderBody>()
    val newlyParsedBlocks = mutableMapOf<SinglePageNormalizedBlocksKey, List<HtmlBlock>>()
    val postIndex = mutableMapOf<Long, Int>()
    val pageByPid = mutableMapOf<Long, Int>()
    val bounds = mutableMapOf<Int, IntRange>()
    val context = currentCoroutineContext()
    for (page in pages.keys.sorted()) {
        val startIndex = posts.size
        for (post in pages.getValue(page)) {
            context.ensureActive()
            val pid = post.pid.value.toLong()
            if (pid in postIndex) continue
            val old = previous[pid]
            bodies[pid] = if (old != null && old.sourceHtml == post.contentHtml) {
                old
            } else {
                val html = if (mode == null) post.contentHtml else convertReaderHtml(post.contentHtml, mode)
                // LazyColumn measures the first row before restoring a saved or targeted post.
                val prepareOpeningBody = prepareOpeningSinglePageBodies ||
                    (openingScrollPostId != null && (posts.isEmpty() || pid == openingScrollPostId))
                prepareReaderBody(post, html, prepareOpeningBody) { blocks, segmented ->
                    if (!retainNormalizedBlocks && segmented) return@prepareReaderBody
                    if (newlyParsedBlocks.size >= DEFAULT_NORMALIZED_BLOCK_CAPACITY) {
                        newlyParsedBlocks.remove(newlyParsedBlocks.keys.first())
                    }
                    newlyParsedBlocks[SinglePageNormalizedBlocksKey(pid, html)] = blocks
                }
            }
            pageByPid[pid] = page
            postIndex[pid] = posts.size
            posts += post
        }
        if (startIndex < posts.size) bounds[page] = startIndex..posts.lastIndex
    }
    return ReaderPostsProjection(mode, posts, bodies, newlyParsedBlocks, postIndex, pageByPid, bounds)
}

internal data class ReaderBodySegment(
    val blocks: List<HtmlBlock>,
    val anchorBlockId: String?,
    val anchorBlockType: String?,
    val imageSource: String? = null,
    val imageOccurrence: Int? = null,
)

private fun Map<Int, ThreadReaderPageProgressState>.indexForPostPage(
    current: ThreadReaderPageProgressState,
    requested: Int,
): Int? {
    val local = requested.coerceIn(0, current.currentPostPageCount - 1)
    // The planner emits all body and footer pages of a post together.
    val index = current.currentPageIndex - current.currentPostPageIndex + local
    val candidate = this[index]
    if (candidate != null && candidate.currentPostId == current.currentPostId && candidate.currentPostPageIndex == local) {
        return index
    }
    // Preserve encounter order if a future layout interleaves different posts.
    return values.firstOrNull { it.currentPostId == current.currentPostId && it.currentPostPageIndex == local }
        ?.currentPageIndex
}

private data class ThreadReaderSinglePageSession(
    val layoutResult: ThreadReaderSinglePageLayoutResult,
    val currentPageIndex: Int,
    val stablePageId: String,
    val anchor: ThreadReaderReadingAnchor?,
    val layoutKey: Any,
    val generation: Int,
)

private const val FOOTER_SECTION_PREFIX = "Footer:"

internal fun footerSectionAnchor(section: PostFooterSection): String = "$FOOTER_SECTION_PREFIX${section.name}"

internal fun footerSectionAnchor(sections: Set<PostFooterSection>): String =
    "$FOOTER_SECTION_PREFIX${sections.sortedBy { it.ordinal }.joinToString(",") { it.name }}"

internal fun footerSectionsForAnchorBlockType(anchorBlockType: String?): Set<PostFooterSection> {
    val sectionNames = anchorBlockType?.removePrefix(FOOTER_SECTION_PREFIX)
        ?.takeIf { it != anchorBlockType }
        ?: return PostFooterSection.All
    val sections = sectionNames
        .split(',')
        .mapNotNull { name -> PostFooterSection.entries.firstOrNull { it.name == name } }
        .toSet()
    return sections.ifEmpty { PostFooterSection.All }
}

private fun buildReaderEntries(
    posts: List<Post>,
    preparedBodies: Map<Long, PreparedReaderBody>,
    pageByPid: Map<Long, Int>,
    isNovelThread: Boolean,
    isSinglePageMode: Boolean,
    restoredSectionLayouts: Map<Long, Boolean>,
    showRegularFirstPostTagBanner: Boolean,
    showNovelFirstPostTagBanner: Boolean,
): List<ReaderListEntry> = buildList {
    posts.forEachIndexed { index, post ->
        val postId = post.pid.value.toLong()
        val postPage = pageByPid[postId] ?: 1
        val segmentedBody = preparedBodies.getValue(postId).segments

        if (segmentedBody.isNullOrEmpty()) {
            val separateHeavyFooter = !isSinglePageMode && post.number > 1 && preparedBodies.getValue(postId).imageUrls.isEmpty() &&
                (restoredSectionLayouts[postId] ?: (post.rateBlock.rates.size >= 10))
            add(
                ReaderListEntry(
                    key = "post-$postId",
                    contentType = "thread_post",
                    kind = ReaderEntryKind.WholePost,
                    anchorBlockId = if (separateHeavyFooter) SCROLL_POST_BODY else null,
                    post = post,
                    postIndex = index,
                )
            )
            if (separateHeavyFooter) {
                add(
                    ReaderListEntry(
                        key = "post-$postId-footer",
                        contentType = "thread_post_footer",
                        kind = ReaderEntryKind.SegmentedFooter,
                        post = post,
                        postIndex = index,
                        anchorBlockId = SCROLL_POST_FOOTER,
                    )
                )
            }
        } else {
            add(
                ReaderListEntry(
                    key = "post-$postId-header",
                    contentType = "thread_post_header",
                    kind = ReaderEntryKind.SegmentedHeader,
                    post = post,
                    postIndex = index,
                )
            )
            segmentedBody.forEachIndexed { segmentIndex, segment ->
                add(
                    ReaderListEntry(
                        key = "post-$postId-segment-$segmentIndex",
                        contentType = if (segment.anchorBlockType == "Image") "thread_post_image_segment" else "thread_post_text_segment",
                        kind = ReaderEntryKind.SegmentedBody,
                        post = post,
                        postIndex = index,
                        bodyBlocks = segment.blocks,
                        anchorBlockId = segment.anchorBlockId,
                        anchorBlockType = segment.anchorBlockType,
                        imageSource = segment.imageSource,
                        imageOccurrence = segment.imageOccurrence,
                    )
                )
            }
            add(
                ReaderListEntry(
                    key = "post-$postId-footer",
                    contentType = "thread_post_footer",
                    kind = ReaderEntryKind.SegmentedFooter,
                    post = post,
                    postIndex = index,
                )
            )
        }

        if (post.isFirst && postPage == 1 && showRegularFirstPostTagBanner) {
            add(
                ReaderListEntry(
                    key = "post-$postId-regular-tag-banner",
                    contentType = "thread_banner",
                    kind = ReaderEntryKind.RegularTagBanner,
                    post = post,
                    postIndex = index,
                )
            )
        }

        if (isNovelThread) {
            if (post.isFirst && postPage == 1 && showNovelFirstPostTagBanner) {
                add(
                    ReaderListEntry(
                        key = "post-$postId-novel-tag-banner",
                        contentType = "thread_banner",
                        kind = ReaderEntryKind.NovelTagBanner,
                        post = post,
                        postIndex = index,
                    )
                )
            }
            add(
                ReaderListEntry(
                    key = "post-$postId-novel-comment-banner",
                    contentType = "thread_banner",
                    kind = ReaderEntryKind.NovelCommentBanner,
                    post = post,
                    postIndex = index,
                )
            )
        }

        if (index < posts.lastIndex) {
            add(
                ReaderListEntry(
                    key = "post-$postId-separator",
                    contentType = "thread_separator",
                    kind = ReaderEntryKind.Separator,
                    post = post,
                    postIndex = index,
                )
            )
        }
    }
}

private data class VisibleEntryRange(
    val firstIndex: Int?,
    val lastIndex: Int?,
)

private data class ReaderCatalogCurrentPosition(
    val page: Int,
    val pid: PostId?,
)

private const val LONG_READER_HTML_THRESHOLD = 16_000
internal const val MAX_READER_TEXT_SEGMENT_CHARS = 4_000

internal fun splitLongReaderTextBlock(block: HtmlBlock.Text): List<HtmlBlock.Text> {
    val text = block.annotatedString.text
    if (text.length <= MAX_READER_TEXT_SEGMENT_CHARS) return listOf(block)

    // Projection runs off the UI dispatcher. Do not share the foreground segmenter's mutable LRU.
    val breakMap = buildSafeBreakMap(block, createPlatformTextBoundarySegmenter(UnicodeFallbackTextBoundarySegmenter))
    return buildList {
        var start = 0
        var chunkIndex = 0
        while (start < text.length) {
            val end = breakMap.bestBreak(
                start = start,
                maxEndExclusive = start + MAX_READER_TEXT_SEGMENT_CHARS,
            )
            add(
                block.copy(
                    annotatedString = block.annotatedString.subSequence(start, end),
                    paragraphStartOffsets = block.paragraphStartOffsets.sliceParagraphStartOffsets(start, end),
                    anchorId = "${block.anchorId}-$chunkIndex",
                )
            )
            start = end
            chunkIndex++
        }
    }
}

private fun HtmlBlock.readerTextLength(): Int = when (this) {
    is HtmlBlock.Text -> annotatedString.length
    is HtmlBlock.Code -> codeText.length
    is HtmlBlock.Quote -> contentBlocks.sumOf { it.readerTextLength() }
    is HtmlBlock.Collapse -> contentBlocks.sumOf { it.readerTextLength() }
    is HtmlBlock.Locked -> contentBlocks.sumOf { it.readerTextLength() }
    is HtmlBlock.Table -> rows.sumOf { row ->
        row.cells.sumOf { cell -> cell.blocks.sumOf { it.readerTextLength() } }
    }

    else -> 0
}

private fun readerImagePositions(
    entries: List<ReaderListEntry>,
    preparedBodies: Map<Long, PreparedReaderBody>,
): List<Pair<Int, String>> =
    buildList {
        entries.forEachIndexed { index, entry ->
            if (entry.kind == ReaderEntryKind.WholePost) {
                for (url in preparedBodies[entry.post.pid.value.toLong()]?.imageUrls.orEmpty()) {
                    add(index to normalizeImageUrl(url))
                }
            } else {
                for (block in entry.bodyBlocks) {
                    when (block) {
                        is HtmlBlock.Text -> Unit
                        is HtmlBlock.Image -> add(index to normalizeImageUrl(block.url))
                        else -> for (url in block.singlePageImageUrls()) add(index to normalizeImageUrl(url))
                    }
                }
            }
        }
    }

private data class ReaderImageWindow(
    val visible: Set<String>,
    val adjacent: Set<String>,
) {
    val all: Set<String> get() = visible + adjacent
}

private fun nearbyReaderImages(
    images: List<Pair<Int, String>>,
    firstVisibleEntry: Int,
    lastVisibleEntry: Int,
): ReaderImageWindow {
    // Positions are appended in entry order, including repeated images in one entry.
    fun boundary(entry: Int, includeEqual: Boolean): Int {
        var low = 0
        var high = images.size
        while (low < high) {
            val mid = (low + high) ushr 1
            val position = images[mid].first
            if (position < entry || (includeEqual && position == entry)) low = mid + 1 else high = mid
        }
        return low
    }
    val first = boundary(firstVisibleEntry, includeEqual = false)
    val after = boundary(lastVisibleEntry, includeEqual = true)
    val visible = images.subList(first, after).mapTo(mutableSetOf()) { it.second }
    val adjacent = buildSet {
        for (i in after until minOf(after + 3, images.size)) add(images[i].second)
        for (i in first - 1 downTo maxOf(first - 2, 0)) add(images[i].second)
        removeAll(visible)
    }
    return ReaderImageWindow(visible, adjacent)
}

private fun groupReaderBlocks(blocks: List<HtmlBlock>): List<List<HtmlBlock>> {
    val groups = mutableListOf<List<HtmlBlock>>()
    val current = mutableListOf<HtmlBlock>()
    var currentLength = 0

    fun flush() {
        if (current.isEmpty()) return
        groups += current.toList()
        current.clear()
        currentLength = 0
    }

    blocks.forEach { block ->
        val blockLength = block.readerTextLength()
        if (current.isNotEmpty() && currentLength + blockLength > MAX_READER_TEXT_SEGMENT_CHARS) flush()
        current += block
        currentLength += blockLength
        if (currentLength >= MAX_READER_TEXT_SEGMENT_CHARS) flush()
    }
    flush()
    return groups
}

internal fun splitLongReaderBlock(block: HtmlBlock): List<HtmlBlock> = when (block) {
    is HtmlBlock.Text -> splitLongReaderTextBlock(block)
    is HtmlBlock.Code -> block.codeText.chunked(MAX_READER_TEXT_SEGMENT_CHARS).mapIndexed { index, text ->
        block.copy(codeText = text, anchorId = "${block.anchorId}-$index")
    }

    is HtmlBlock.Quote -> groupReaderBlocks(block.contentBlocks.flatMap(::splitLongReaderBlock)).mapIndexed { index, blocks ->
        block.copy(contentBlocks = blocks, anchorId = "${block.anchorId}-$index")
    }

    is HtmlBlock.Collapse -> groupReaderBlocks(block.contentBlocks.flatMap(::splitLongReaderBlock)).mapIndexed { index, blocks ->
        block.copy(contentBlocks = blocks, anchorId = "${block.anchorId}-$index")
    }

    is HtmlBlock.Locked -> groupReaderBlocks(block.contentBlocks.flatMap(::splitLongReaderBlock)).mapIndexed { index, blocks ->
        block.copy(contentBlocks = blocks, anchorId = "${block.anchorId}-$index")
    }

    else -> listOf(block)
}

private inline fun prepareReaderBody(
    post: Post,
    contentHtml: String,
    prepareOpeningBody: Boolean,
    onParsed: (List<HtmlBlock>, segmented: Boolean) -> Unit,
): PreparedReaderBody {
    val shouldSegmentImages = contentHtml.hasReaderImageTag()
    val shouldSegmentLongText = contentHtml.length >= LONG_READER_HTML_THRESHOLD
    val shouldSegment = shouldSegmentImages || shouldSegmentLongText
    val blocks = if (shouldSegment || prepareOpeningBody) {
        try {
            normalizeHtmlBlocks(HtmlParser.parseHtml(contentHtml))
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            // A speculative short-body parse must not turn a successful fetch into a load error.
            if (shouldSegment) throw error else null
        }
    } else null
    val segments = if (shouldSegment && blocks != null) {
        buildReaderBodySegments(blocks, shouldSegmentImages, shouldSegmentLongText)
    } else null
    if (blocks != null) onParsed(blocks, segments != null)
    return PreparedReaderBody(
        sourceHtml = post.contentHtml,
        imageUrls = if (shouldSegmentImages) post.readerImageUrls() else emptyList(),
        displayHtml = contentHtml,
        segments = segments,
    )
}

private fun buildReaderBodySegments(
    blocks: List<HtmlBlock>,
    shouldSegmentImages: Boolean,
    shouldSegmentLongText: Boolean,
): List<ReaderBodySegment>? {
    if (blocks.isEmpty()) return null

    val segments = mutableListOf<ReaderBodySegment>()
    val currentBlocks = mutableListOf<HtmlBlock>()
    var currentTextLength = 0

    fun flushCurrentBlocks() {
        if (currentBlocks.isEmpty()) return
        val firstBlock = currentBlocks.first()
        segments += ReaderBodySegment(
            blocks = currentBlocks.toList(),
            anchorBlockId = firstBlock.anchorId.takeIf { it.isNotBlank() },
            anchorBlockType = if (currentBlocks.size == 1) firstBlock::class.simpleName else "Mixed",
        )
        currentBlocks.clear()
        currentTextLength = 0
    }

    val segmentableBlocks = if (shouldSegmentLongText) blocks.flatMap(::splitLongReaderBlock) else blocks

    val occurrences = mutableMapOf<String, Int>()
    segmentableBlocks.forEach { block ->
        if (block is HtmlBlock.Image && !block.isEmoticon && shouldSegmentImages) {
            val source = readerImageSourceId(block.url)
            val occurrence = occurrences[source] ?: 0
            occurrences[source] = occurrence + 1
            flushCurrentBlocks()
            segments += ReaderBodySegment(
                blocks = listOf(block),
                anchorBlockId = block.anchorId.takeIf { it.isNotBlank() },
                anchorBlockType = "Image",
                imageSource = source,
                imageOccurrence = occurrence,
            )
        } else {
            val blockTextLength = block.readerTextLength()
            if (currentBlocks.isNotEmpty() && currentTextLength + blockTextLength > MAX_READER_TEXT_SEGMENT_CHARS) {
                flushCurrentBlocks()
            }
            currentBlocks += block
            currentTextLength += blockTextLength
            if (currentTextLength >= MAX_READER_TEXT_SEGMENT_CHARS) flushCurrentBlocks()
        }
    }
    flushCurrentBlocks()

    val imageSegmentCount = segments.count { it.anchorBlockType == "Image" }
    return when {
        shouldSegmentLongText && segments.size > 1 -> segments
        imageSegmentCount > 0 -> segments
        else -> null
    }
}

@Composable
internal fun ThreadReaderScreen(
    tid: ThreadId,
    title: String,
    threadType: ReadHistoryRepository.ThreadEntryType = ReadHistoryRepository.ThreadEntryType.Normal,
    authorId: UserId? = null,
    initialPage: Int = 1,
    targetPid: PostId? = null,
    catalogCoverTargetType: ContentCoverRepository.TargetType? = null,
    catalogCoverTargetId: Long? = null,
    catalogTagId: TagId? = null,
    catalogTagName: String? = null,
    catalogTagPage: Int? = null,
    catalogRssSubscriptionId: Long? = null,
    catalogRssTitle: String? = null,
    catalogRssQuery: String? = null,
    catalogRssPage: Int? = null,
    openingImage: ReadHistoryRepository.ImageReadingHistory? = null,
    offlineOnly: Boolean = false,
    offlinePage: ThreadPageDownloadKey? = null,
    modeSwitchRequest: IThreadReaderScreen? = null,
) {
    val fromModeSwitch = modeSwitchRequest != null
    val errorMessages = LocalForumErrorMessageResolver.current
    DebugRecomposeProbe("ThreadReaderScreen", tid.value.toString())
    val colors = YamiboTheme.colors
    val appSettingsRepository = LocalAppSettingsRepository.current
    val novelSettingsRepository = LocalNovelReaderSettingsRepository.current
    val threadRepository = LocalThreadRepository.current
    val downloadRepository = LocalDownloadRepository.current
    val downloadQueue = downloadRepository.queue.collectAsState()
    val threadDownloadEntries by remember(downloadQueue, tid, authorId) {
        derivedStateOf(structuralEqualityPolicy()) {
            downloadQueue.value.mapNotNull { entry ->
                val key = entry.key as? ThreadPageDownloadKey ?: return@mapNotNull null
                if (key.tid == tid.value && key.authorId == authorId?.value) key to entry else null
            }
        }
    }
    val favoriteRepository = LocalFavoriteRepository.current
    val readHistoryRepo = LocalReadHistoryRepository.current
    val contentCoverRepository = LocalContentCoverRepository.current
    val bookMarkRepository = LocalBookMarkRepository.current
    val chapterStateRepository = LocalChapterStateRepository.current
    ReadingTimeTracker()
    val navigator = LocalNavigator.current
    val platformContext = LocalPlatformContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val textMeasurer = rememberTextMeasurer()
    val perfDebugEnabled = isThreadReaderPerfDebugEnabled()
    val referencePlanningEnabled = isThreadReaderReferencePlanningEnabled()
    val singlePagePlanningMetrics = remember(tid, perfDebugEnabled) {
        if (perfDebugEnabled) ThreadReaderPlanningMetrics() else null
    }
    val singlePagePlanningCache = remember(tid) { ThreadReaderSinglePagePlanningCache() }
    val progressCoordinator = remember(tid, chapterStateRepository, scope) {
        ReaderProgressCoordinator(
            repository = chapterStateRepository,
            parentId = tid.value.toLong(),
            scope = scope,
        )
    }
    val listState = rememberLazyListState()
    val isNovelThread = threadType == ReadHistoryRepository.ThreadEntryType.Novel && authorId != null
    val keepSystemBarsBackground = novelSettingsRepository.keepSystemBarsBackground.state()
    val readerText = readerTextSettings()
    val favoriteAddDownloadPromptEnabled = appSettingsRepository.favoriteAddDownloadPromptEnabled.state()
    val readerFontId = novelSettingsRepository.readerFontId.state()
    val readerContentWidthFraction = novelSettingsRepository.contentWidthFraction.state()
    val scrollButtonDisplayMode = novelSettingsRepository.scrollButtonDisplayMode.state()
    val scrollButtonDirectionThreshold = novelSettingsRepository.scrollButtonDirectionThreshold.state()
    val scrollButtonJumpTarget = novelSettingsRepository.scrollButtonJumpTarget.state()
    val showPageProgressHint = novelSettingsRepository.showPageProgressHint.state()
    val threadReaderMode = novelSettingsRepository.threadReaderMode.state()
    val touchZoneLayout = novelSettingsRepository.threadTouchZone.state()
    val reverseTouchZones = novelSettingsRepository.threadReverseTouchZones.state()
    val isSinglePageMode = threadReaderMode != ThreadReaderMode.SCROLL_CONTINUOUS
    val readerSystemTopPadding = if (keepSystemBarsBackground) {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    } else {
        0.dp
    }
    val readerSystemBottomPadding = if (keepSystemBarsBackground) {
        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    } else {
        0.dp
    }
    val singlePageTopReadingPadding = readerSystemTopPadding + 16.dp
    val singlePageBottomReadingPadding = readerSystemBottomPadding + 40.dp

    var state by remember { mutableStateOf<ReaderState>(ReaderState.Loading) }
    var readerViewportHeightPx by remember { mutableIntStateOf(0) }
    var measuredViewportWidthPx by remember { mutableIntStateOf(0) }
    val singlePageContentHeightPx = if (isSinglePageMode) {
        val reservedPx = with(density) {
            (singlePageTopReadingPadding + singlePageBottomReadingPadding).roundToPx()
        }
        (readerViewportHeightPx - reservedPx).coerceAtLeast(1)
    } else 0
    var posts by remember { mutableStateOf<List<Post>>(emptyList()) }
    var postIndexByPid by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var pageByPid by remember { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var pageIndexBounds by remember { mutableStateOf<Map<Int, IntRange>>(emptyMap()) }
    var currentThreadPage by remember { mutableStateOf<ThreadPage?>(null) }
    val threadInfo by remember { derivedStateOf { currentThreadPage?.thread } }
    val threadForum by remember { derivedStateOf { currentThreadPage?.forum } }
    var loadedPageSnapshots by remember { mutableStateOf(emptyMap<Int, ThreadPage>()) }
    val threadPoll by remember { derivedStateOf { loadedPageSnapshots[1]?.readerPoll() } }
    val loadedPages by remember { derivedStateOf { loadedPageSnapshots.keys } }
    var currentPageFetching by remember { mutableStateOf(1) }
    var totalPages by remember { mutableStateOf(1) }
    var isLoadingNextPage by remember { mutableStateOf(false) }

    val loadedPostsByPage = remember { mutableStateMapOf<Int, List<Post>>() }
    // Catalog browsing must not insert pages into the reader or move its anchor.
    val catalogPostsByPage = remember(tid, authorId) { mutableStateMapOf<Int, List<Post>>() }
    val postHeightCache = remember(tid) { mutableStateMapOf<Long, Int>() }
    val imageHeightCache = remember(tid) { mutableStateMapOf<String, Int>() }
    val imageAspectRatioCache = remember(tid) { mutableStateMapOf<String, Float>() }
    var activeImageGeometrySnapshot by remember(tid, targetPid) {
        mutableStateOf<Map<String, Float>>(emptyMap())
    }
    var imageGeometryPreflightReady by remember(tid, targetPid) { mutableStateOf(false) }
    val pendingPostHeights = remember(tid) { mutableStateMapOf<Long, Int>() }
    val loadedImageUrlsByPost = remember(tid) { mutableStateMapOf<Long, Set<String>>() }
    val imagePrefetchSemaphore = remember(tid) { Semaphore(permits = 2) }
    val failedAutoLoadPages = remember(tid) { mutableStateMapOf<Int, String>() }
    val failedImageMessages = remember(tid) { mutableStateMapOf<String, String>() }
    val imageRetryKeys = remember(tid) { mutableStateMapOf<String, Int>() }

    var showMenu by remember { mutableStateOf(false) }
    var showSettingsPanel by remember { mutableStateOf(false) }
    var showReadingMode by remember(tid) { mutableStateOf(false) }
    var showDownloadSheet by remember { mutableStateOf(false) }
    var downloadSheetOpenedAfterFavorite by remember { mutableStateOf(false) }
    var downloadSheetPage by remember(tid, authorId) { mutableIntStateOf(initialPage) }
    var showRefreshDownloadedDialog by remember { mutableStateOf(false) }
    var showDownloadedLastPageWarning by remember { mutableStateOf(false) }
    var dismissedUpdateWarningPages by remember(tid, authorId) { mutableStateOf(emptySet<Int>()) }
    var scrollJumpButtonPointsDown by remember { mutableStateOf(false) }
    var isJumpingToEdge by remember { mutableStateOf(false) }
    var showScrollJumpButtonAfterSlide by remember { mutableStateOf(false) }
    var singlePageSession by remember(tid, targetPid) {
        mutableStateOf<ThreadReaderSinglePageSession?>(null)
    }
    var previousThreadReaderMode by remember(tid, targetPid) { mutableStateOf(threadReaderMode) }
    var singlePageDragPreviewOffsetPx by remember { mutableFloatStateOf(0f) }
    var singlePageDragPreviewAxisSizePx by remember { mutableFloatStateOf(1f) }
    var singlePageTurnAnimating by remember { mutableStateOf(false) }
    var committedSinglePageOverlay by remember(tid, targetPid) { mutableStateOf<ReaderListEntry?>(null) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    var catalogRequested by remember(tid, authorId, drawerState) { mutableStateOf(drawerState.isOpen) }

    val authRepo = LocalAuthRepository.current
    val feedbackController = LocalAppFeedbackController.current
    val appTaskManager = LocalAppTaskManager.current

    // isOpen changes only after the animation; cover the status bar from its start.
    val catalogVisible = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open
    val readerUsesBrownSystemBar = { showMenu || showSettingsPanel || catalogVisible }
    ReaderSystemBars(readerUsesBrownSystemBar)

    var hasRestoredPosition by remember(tid, targetPid) { mutableStateOf(false) }
    var pendingSavedPosition by remember(tid, targetPid) { mutableStateOf<ThreadReadingHistory?>(null) }
    // A legacy whole-post ratio includes its footer. Keep its original geometry for this visit.
    var restoredSectionLayouts by remember(tid, targetPid) { mutableStateOf(emptyMap<Long, Boolean>()) }
    var centeredEntry by remember(tid, targetPid) { mutableStateOf<Pair<String, Float>?>(null) }
    var hasResolvedInitialHistoryLookup by remember(tid, targetPid) { mutableStateOf(targetPid != null) }
    var imageGeometryPriorityPostId by remember(tid, targetPid) {
        mutableStateOf(targetPid?.value?.toLong())
    }
    var isRestoringSavedPosition by remember { mutableStateOf(false) }
    var preserveRestoredProgress by remember(tid, authorId, threadType) { mutableStateOf(false) }
    var allowAdjacentPagePreload by remember(tid, authorId, threadType) { mutableStateOf(false) }
    var canPersistReadingState by remember(tid, targetPid) { mutableStateOf(false) }
    var hasPresentedInitialSinglePage by remember(tid, targetPid) { mutableStateOf(false) }
    var pendingTargetPid by remember(tid, targetPid) { mutableStateOf<Long?>(null) }
    var pendingCatalogTargetPid by remember(tid) { mutableStateOf<Long?>(null) }
    var lastReadingSnapshot by remember(tid) {
        mutableStateOf<ReaderPersistenceSnapshot?>(null)
    }
    val threadHistoryOrigin = when {
        catalogTagId != null -> ReadHistoryRepository.ThreadHistoryOrigin.TagCatalog
        catalogRssSubscriptionId != null -> ReadHistoryRepository.ThreadHistoryOrigin.RssCatalog
        else -> ReadHistoryRepository.ThreadHistoryOrigin.Direct
    }

    /** Extract image URL for thread avatar based on forum type */
    var coverUrl by remember { mutableStateOf<String?>(null) }
    var restoredCover by remember(tid, threadType, authorId) { mutableStateOf<String?>(null) }
    var manualCoverUrlOverride by remember(tid) { mutableStateOf<String?>(null) }
    val coverKey = remember(tid, threadType) {
        ContentCoverRepository.Key(threadType.toCoverTargetType(), tid.value.toLong())
    }
    val catalogCoverKey = remember(catalogCoverTargetType, catalogCoverTargetId) {
        if (catalogCoverTargetType == ContentCoverRepository.TargetType.TagManga ||
            catalogCoverTargetType == ContentCoverRepository.TargetType.RssSearch
        ) {
            catalogCoverTargetId?.let { ContentCoverRepository.Key(catalogCoverTargetType, it) }
        } else {
            null
        }
    }
    val catalogCoverLabel = when (catalogCoverKey?.targetType) {
        ContentCoverRepository.TargetType.TagManga -> i18n("設為標籤封面")
        ContentCoverRepository.TargetType.RssSearch -> i18n("設為RSS封面")
        else -> null
    }
    val catalogCoverSavedMessage = when (catalogCoverKey?.targetType) {
        ContentCoverRepository.TargetType.TagManga -> i18n("已設為標籤封面")
        ContentCoverRepository.TargetType.RssSearch -> i18n("已設為RSS封面")
        else -> null
    }
    val canonicalCover by remember(contentCoverRepository, coverKey) {
        contentCoverRepository.observeCover(coverKey)
    }.collectAsState(null)
    val threadCoverResolver = remember(threadRepository) { ThreadCoverResolver(threadRepository) }
    var showFavoriteDialog by remember { mutableStateOf(false) }
    var favoriteDialogCategories by remember {
        mutableStateOf<List<FavoriteStoreRepository.FavoriteCategory>>(emptyList())
    }
    var favoriteDialogCategorySelection by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var favoriteDialogSelection by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var favoriteDialogOptions by remember {
        mutableStateOf<List<FavoriteStoreRepository.FavoriteCollectionOption>>(
            emptyList()
        )
    }
    var isFavorited by remember { mutableStateOf(false) }
    var postBookMarkEntries by remember { mutableStateOf<Map<Long, BookMarkRepository.Entry>>(emptyMap()) }
    var catalogActionPost by remember { mutableStateOf<Post?>(null) }
    var observedDownloadedPages by remember { mutableStateOf<Set<Int>?>(null) }

    suspend fun reloadPostBookMarks() {
        postBookMarkEntries = bookMarkRepository
            .getEntriesByParent(BookMarkRepository.TargetType.ThreadPost, tid.value.toLong())
            .associateBy { it.targetId }
    }

    fun resolveValidCoverUrl(rawUrl: String?): String? {
        if (
            rawUrl == null ||
            rawUrl.contains("none.gif") ||
            rawUrl.contains("smiley/") ||
            rawUrl.contains("face")
        ) {
            return null
        }
        return normalizeImageUrl(rawUrl)
    }

    LaunchedEffect(canonicalCover?.resolvedUrl) {
        canonicalCover?.resolvedUrl?.let { coverUrl = it }
    }

    if (state is ReaderState.Success) {
        val firstPagePosts = loadedPostsByPage[1]
        val historyCover = restoredCover
        LaunchedEffect(coverKey, catalogCoverKey, firstPagePosts, historyCover) {
            val findForumCover = threadType == ReadHistoryRepository.ThreadEntryType.Normal && firstPagePosts != null
            if (!findForumCover && historyCover == null) return@LaunchedEffect
            try {
                withContext(Dispatchers.IO) {
                    val resolved = if (findForumCover) threadCoverResolver.resolve(tid) else null
                    val automatic = resolved ?: historyCover ?: return@withContext
                    contentCoverRepository.setAutomaticCover(coverKey, automatic)
                    catalogCoverKey?.let { contentCoverRepository.setAutomaticCover(it, automatic) }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Logger.w("ThreadReaderScreen", "Failed to update reader cover", error)
            }
        }
    }

    fun favoriteTarget(coverOverride: String? = coverUrl): FavoriteTargetPayload.Thread {
        val currentTitle = threadInfo?.title ?: title
        val firstPost = loadedPostsByPage[1]?.firstOrNull { it.isFirst } ?: posts.firstOrNull { it.isFirst }
        return FavoriteTargetPayload.Thread(
            tid = tid,
            title = currentTitle,
            threadType = threadType,
            authorId = authorId,
            coverUrl = coverOverride,
            lastUpdatedTime = firstPost?.lastEditedTime()?.epochMillisOrNull()
                ?: firstPost?.timeCreate?.epochMillisOrNull(),
            forumId = threadForum?.fid,
            forumName = threadForum?.name,
        )
    }

    fun launchFavoriteTask(action: String, operation: suspend () -> Unit) {
        appTaskManager.launch(
            key = AppTaskKey("favorite:$action:thread:${tid.value}"),
            operation = operation,
        )
    }

    fun launchDownloadTask(action: String, operation: suspend () -> Unit) {
        appTaskManager.launch(
            key = AppTaskKey("download:$action:thread:${tid.value}"),
            operation = operation,
        )
    }

    val favoriteActions = rememberFavoriteActions(
        scope = scope,
        surface = FavoriteActionSurface.Reader,
        currentThread = { favoriteTarget() },
    ) {
        if (favoriteAddDownloadPromptEnabled) {
            downloadSheetOpenedAfterFavorite = true
            showDownloadSheet = true
        }
    }

    LaunchedEffect(
        tid,
        threadType,
        authorId,
        coverUrl,
        threadInfo != null,
        threadForum?.fid,
        threadForum?.name,
        title,
        favoriteActions.refreshToken,
    ) {
        // Wait for the forum metadata instead of writing null fields during the slide-in.
        if (threadInfo != null) favoriteRepository.syncFavoriteMetadata(favoriteTarget())
    }

    fun getFormHash(): FormHash? {
        return authRepo.currentFormHash()
    }

    var refreshThreadAfterVote: (suspend () -> Unit)? = null

    val handleVote: suspend (List<PollOptionId>) -> Boolean = { optionIds ->
        val formHash = getFormHash()
        val fId = threadForum?.fid
        if (formHash == null || fId == null) {
            feedbackController.post(i18n("獲取登入資訊失敗，請重新登入"))
            false
        } else {
            when (val res = threadRepository.votePoll(fId, tid, optionIds, formHash)) {
                is YamiboResult.Success -> {
                    feedbackController.post(i18n("投票成功，正在刷新頁面..."))
                    refreshThreadAfterVote?.invoke()
                    true
                }

                else -> {
                    feedbackController.post(i18n("投票失敗: {}", i18n(errorMessages.resolve(res))))
                    false
                }
            }
        }
    }

    val handleRate: (PostId, List<CreditScore>, String, Boolean) -> Unit = { pid, scores, reason, noticeAuthor ->
        val formHash = getFormHash()
        if (formHash == null) {
            feedbackController.post(i18n("獲取登入資訊失敗，請重新登入"))
        } else {
            scope.launch {
                when (val res = threadRepository.ratePost(tid, pid, scores, reason, formHash, noticeAuthor)) {
                    is YamiboResult.Success -> feedbackController.post(i18n("評分成功，刷新後更新評分/點評狀態"))
                    else -> feedbackController.post(i18n("評分失敗: {}", i18n(errorMessages.resolve(res))))
                }
            }
        }
    }

    val handleComment: (PostId, String) -> Unit = { pid, message ->
        val formHash = getFormHash()
        if (formHash == null) {
            feedbackController.post(i18n("獲取登入資訊失敗，請重新登入"))
        } else {
            scope.launch {
                when (val res = threadRepository.commentPost(tid, pid, message, formHash)) {
                    is YamiboResult.Success -> feedbackController.post(i18n("點評成功，刷新後更新評分/點評狀態"))
                    else -> feedbackController.post(i18n("點評失敗: {}", i18n(errorMessages.resolve(res))))
                }
            }
        }
    }

    val handleReply: (PostId?) -> Unit = { pid ->
        val replyPageUrl = if (pid == null) normalizeYamiboUrl("forum.php?mod=post&action=reply&tid=${tid.value}&reppost=0&page=${loadedPages.maxOrNull() ?: 1}&mobile=2")
        else normalizeYamiboUrl("forum.php?mod=post&action=reply&tid=${tid.value}&repquote=${pid.value}&page=1&mobile=2")
        navigator.navigate(
            IActionWebView(
                title = i18n("發表回復"),
                initialUrl = replyPageUrl,
                successCondition = { url -> url.contains("mod=viewthread") && url.contains("tid=") },
                onSuccess = { feedbackController.post(i18n("回復已發表，請刷新頁面查看")) },
            )
        )
    }

    val chineseConversionRepository = LocalChineseConversionRepository.current
    val chineseConversionMode by chineseConversionRepository.currentMode.collectAsState()
    var appliedConversionMode by remember { mutableStateOf<ChineseConversionMode?>(null) }
    var convertedContentVersion by remember { mutableIntStateOf(0) }
    var preparedBodies by remember { mutableStateOf<Map<Long, PreparedReaderBody>>(emptyMap()) }
    val pageProjectionMutex = remember { Mutex() }

    suspend fun prepareReaderPosts(
        pageNumber: Int? = null,
        incoming: List<Post> = emptyList(),
        openingProjection: ReaderPostsProjection? = null,
    ) = pageProjectionMutex.withLock {
        if (pageNumber == null && (posts.isEmpty() || appliedConversionMode == chineseConversionRepository.currentMode.value)) {
            return@withLock false
        }
        // A competing page load may have committed while the opening page was being prepared.
        if (openingProjection != null && pageNumber != null && pageNumber in loadedPostsByPage) return@withLock false
        val pages = loadedPostsByPage.toMutableMap()
        if (pageNumber != null) pages[pageNumber] = incoming

        while (true) {
            val mode = chineseConversionRepository.currentMode.value
            val previous = if (mode == appliedConversionMode) preparedBodies else emptyMap()
            val projected = openingProjection?.takeIf { pages.size == 1 && it.mode == mode }
                ?: withContext(Dispatchers.Default) {
                    chineseConversionRepository.projectReaderPosts(pages, mode, previous, isSinglePageMode)
                }
            if (mode != chineseConversionRepository.currentMode.value) continue
            if (mode != appliedConversionMode || (mode != null && pageNumber != null)) convertedContentVersion++
            appliedConversionMode = mode
            singlePagePlanningCache.seedNormalizedBlocks(projected.newlyParsedBlocks)
            preparedBodies = projected.bodies
            if (pageNumber != null) loadedPostsByPage[pageNumber] = incoming
            // Hide the network-only action row in both the page planner and the actual footer.
            // The cached page must retain the viewer's original permissions.
            posts = if (offlineOnly) projected.posts.map {
                it.copy(permissions = it.permissions.copy(canRate = false, canComment = false, canReply = false))
            } else projected.posts
            postIndexByPid = projected.postIndexByPid
            pageByPid = projected.pageByPid
            pageIndexBounds = projected.pageIndexBounds
            break
        }
        true
    }

    LaunchedEffect(chineseConversionMode) { prepareReaderPosts() }

    val expectedImageUrlsByPost = remember(preparedBodies) {
        preparedBodies.mapValues { (_, body) -> body.imageUrls.map { normalizeImageUrl(it) }.toSet() }
    }
    val forumId = threadForum?.fid
    val htmlLinkContext = remember(tid, title, forumId, authorId, threadType) {
        InAppLinkContext(
            currentTid = tid,
            currentTitle = title,
            currentFid = forumId,
            currentAuthorId = authorId,
            currentThreadType = threadType,
        )
    }
    val isMangaForum = forumId?.let { YamiboForum.isMangaForum(it) } == true
    val isNovelForum = forumId?.let { YamiboForum.isNovelForum(it) } == true
    val showRegularFirstPostTagBanner = isMangaForum || (!isNovelForum && !isNovelThread)
    val showNovelFirstPostTagBanner = isNovelThread && isNovelForum
    val readerEntries = remember(
        posts,
        preparedBodies,
        pageByPid,
        isNovelThread,
        isSinglePageMode,
        restoredSectionLayouts,
        showRegularFirstPostTagBanner,
        showNovelFirstPostTagBanner,
    ) {
        buildReaderEntries(
            posts, preparedBodies, pageByPid, isNovelThread, isSinglePageMode, restoredSectionLayouts,
            showRegularFirstPostTagBanner, showNovelFirstPostTagBanner,
        )
    }
    // Keep the normal on-demand renderer as the fallback for jumps and fast flings.
    LaunchedEffect(listState, readerEntries, preparedBodies, isSinglePageMode) {
        if (isSinglePageMode || readerEntries.isEmpty()) return@LaunchedEffect
        // Separators, banners and segments share the parent post index.
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.let { readerEntries.getOrNull(it.index)?.postIndex }
        }.collectLatest { index ->
            if (index == null) return@collectLatest
            val pid = posts.getOrNull(index + 1)?.pid?.value?.toLong() ?: return@collectLatest
            val body = preparedBodies[pid] ?: return@collectLatest
            if (body.segments != null || body.displayHtml.length >= LONG_READER_HTML_THRESHOLD) return@collectLatest
            singlePagePlanningCache.prepareNextBody(SinglePageNormalizedBlocksKey(pid, body.displayHtml))
        }
    }

    val scrollImagePositions = remember(readerEntries, preparedBodies) {
        readerImagePositions(readerEntries, preparedBodies)
    }
    // A text-only continuous reader needs neither pagination nor a prefetch size.
    val readerViewportWidthPx = if (isSinglePageMode || scrollImagePositions.isNotEmpty()) measuredViewportWidthPx else 0
    LaunchedEffect(
        tid,
        isSinglePageMode,
        readerEntries,
        readerViewportWidthPx,
        singlePageContentHeightPx,
        readerText.fontSize,
        readerText.lineSpacing,
        readerFontId,
        readerContentWidthFraction,
        convertedContentVersion,
        hasResolvedInitialHistoryLookup,
        imageGeometryPriorityPostId,
    ) {
        imageGeometryPreflightReady = false
        if (!isSinglePageMode || !hasResolvedInitialHistoryLookup ||
            readerEntries.isEmpty() || readerViewportWidthPx <= 0
        ) return@LaunchedEffect

        val activePostId = singlePageSession
            ?.layoutResult
            ?.entries
            ?.getOrNull(singlePageSession?.currentPageIndex ?: -1)
            ?.page
            ?.postId
        val priorityPostId = imageGeometryPriorityPostId
            ?: activePostId
            ?: targetPid?.value?.toLong()
            ?: posts.firstOrNull()?.pid?.value?.toLong()
        val anchorBlockId = pendingSavedPosition?.anchorBlockId ?: singlePageSession?.anchor?.blockId
        val anchorEntry = readerEntries.indexOfFirst {
            it.post.pid.value.toLong() == priorityPostId && it.anchorBlockId == anchorBlockId
        }.takeIf { it >= 0 } ?: readerEntries.indexOfFirst {
            it.post.pid.value.toLong() == priorityPostId
        }.coerceAtLeast(0)
        val urls = nearbyReaderImages(scrollImagePositions, anchorEntry, anchorEntry).all.filterNot(MissingThreadImage::isReaderUri)
        if (urls.isEmpty()) {
            activeImageGeometrySnapshot = imageAspectRatioCache.toMap()
            imageGeometryPreflightReady = true
            return@LaunchedEffect
        }

        val imageLoader = SingletonImageLoader.get(platformContext)
        val cookie = authRepo.cookieStore.load().orEmpty()
        val measuredRatios = mutableMapOf<String, Float>()
        withTimeoutOrNull(500.milliseconds) {
            coroutineScope {
                urls.map { imageUrl ->
                    async {
                        imagePrefetchSemaphore.withPermit {
                            try {
                                val request = buildImageRequest(
                                    context = platformContext,
                                    url = imageUrl,
                                    cookie = cookie,
                                    enableCrossfade = false,
                                ).newBuilder()
                                    .size(128, 128)
                                    .memoryCachePolicy(CachePolicy.DISABLED)
                                    .build()
                                val cachedResult = imageLoader.execute(
                                    request.newBuilder()
                                        .networkCachePolicy(CachePolicy.DISABLED)
                                        .build()
                                )
                                val result = cachedResult as? SuccessResult ?: imageLoader.execute(request)
                                if (result is SuccessResult && result.image.width > 0 && result.image.height > 0) {
                                    measuredRatios[imageUrl] =
                                        result.image.height.toFloat() / result.image.width.toFloat()
                                }
                            } catch (error: Exception) {
                                if (error is CancellationException) throw error
                                Logger.w("ThreadReaderScreen", "Image geometry unavailable", error)
                            }
                        }
                    }
                }.awaitAll()
            }
        }
        activeImageGeometrySnapshot = imageAspectRatioCache.toMap() + measuredRatios
        imageGeometryPreflightReady = true
        debugPerfLog {
            "single_page_image_preflight|urls=${urls.size}|resolved=${activeImageGeometrySnapshot.size}|timeoutMs=500"
        }
    }
    val entryIndexByPid = remember(readerEntries) {
        buildMap {
            readerEntries.forEachIndexed { index, entry ->
                val postId = entry.post.pid.value.toLong()
                if (!containsKey(postId)) {
                    put(postId, index)
                }
            }
        }
    }
    val progressEntryRangeByPid = remember(readerEntries) {
        readerEntries
            .withIndex()
            .filter { (_, entry) ->
                when (entry.kind) {
                    ReaderEntryKind.WholePost,
                    ReaderEntryKind.SegmentedHeader,
                    ReaderEntryKind.SegmentedBodyWithHeader,
                    ReaderEntryKind.SegmentedBodyWithHeaderAndFooter,
                    ReaderEntryKind.SegmentedBodyWithFooter,
                    ReaderEntryKind.SegmentedBody,
                    ReaderEntryKind.SegmentedFooter -> true

                    else -> false
                }
            }
            .groupBy { it.value.post.pid.value.toLong() }
            .mapValues { (_, entries) -> entries.first().index..entries.last().index }
    }
    val singlePageMeasuredHeightCache = remember { mutableStateMapOf<String, Int>() }
    val singlePageImagePainterCache = remember(tid) { createReaderImagePainterCache(maxEntries = 24) }
    var singlePageMeasuredHeightVersion by remember { mutableIntStateOf(0) }
    val candidateSinglePageLayoutResult = remember(
        isSinglePageMode,
        threadPoll,
        readerEntries,
        preparedBodies,
        pageByPid,
        initialPage,
        singlePageContentHeightPx,
        readerText,
        readerFontId,
        readerContentWidthFraction,
        convertedContentVersion,
        activeImageGeometrySnapshot,
        readerViewportWidthPx,
        textMeasurer,
        density,
        layoutDirection,
        singlePageMeasuredHeightVersion,
        isNovelThread,
        showRegularFirstPostTagBanner,
        showNovelFirstPostTagBanner,
    ) {
        if (!isSinglePageMode) {
            return@remember ThreadReaderSinglePageLayoutResult(
                entries = emptyList(),
                footerMeasurementSpecs = emptyList(),
            )
        }

        val viewportHeightPx = singlePageContentHeightPx.coerceAtLeast(1)
        val pageVerticalPaddingPx = with(density) { 48.dp.roundToPx() }
        val generation = SinglePagePlanningGenerationKey(
            viewportWidthPx = readerViewportWidthPx,
            readableHeightPx = viewportHeightPx,
            verticalPaddingPx = pageVerticalPaddingPx,
            density = density.density,
            fontScale = density.fontScale,
            layoutDirection = layoutDirection.name,
            contentWidthFraction = readerContentWidthFraction,
            fontSize = readerText.fontSize,
            lineSpacing = readerText.lineSpacing,
            firstLineIndent = readerText.firstLineIndent,
            firstLineIndentChars = readerText.firstLineIndentChars,
            readerFontId = readerFontId,
            tableTextStyle = TextStyle(
                fontFamily = readerText.fontFamily,
                fontWeight = readerText.fontWeight,
                fontStyle = readerText.fontStyle,
            ),
            textMeasurerIdentity = textMeasurer.hashCode(),
            localeEngineId = "platform-default-v1",
            paginationStrategy = if (referencePlanningEnabled) {
                ThreadReaderPaginationStrategy.Reference
            } else {
                ThreadReaderPaginationStrategy.Optimized
            },
            isNovelThread = isNovelThread,
            showRegularFirstPostTagBanner = showRegularFirstPostTagBanner,
            showNovelFirstPostTagBanner = showNovelFirstPostTagBanner,
        )
        singlePagePlanningCache.planLayout(
            generation = generation,
            textMeasurer = textMeasurer,
            density = density,
            readerEntries = readerEntries,
            preparedBodies = preparedBodies,
            poll = threadPoll,
            lastPostIndex = posts.lastIndex,
            pageByPid = pageByPid,
            initialPage = initialPage,
            convertedContentVersion = convertedContentVersion,
            activeImageGeometrySnapshot = activeImageGeometrySnapshot,
            singlePageMeasuredHeightCache = singlePageMeasuredHeightCache,
            singlePagePlanningMetrics = singlePagePlanningMetrics,
        )
    }
    val candidateSinglePageEntries = candidateSinglePageLayoutResult.entries
    val singlePageEntries = singlePageSession?.layoutResult?.entries.orEmpty()
    val singlePageFooterMeasurementSpecs = candidateSinglePageLayoutResult.footerMeasurementSpecs
    val singlePageMeasurementsReady = remember(singlePageFooterMeasurementSpecs, singlePageMeasuredHeightVersion) {
        singlePageFooterMeasurementSpecs.all { spec -> singlePageMeasuredHeightCache.containsKey(spec.key) }
    }
    val singlePageModelIndex = singlePageSession?.currentPageIndex ?: 0
    val singlePageProgressByPageIndex = remember(singlePageEntries, progressEntryRangeByPid, pageByPid, initialPage) {
        if (singlePageEntries.isEmpty()) return@remember emptyMap()
        buildThreadReaderPageProgressStates(
            pageRefs = singlePageEntries.map { it.renderEntry.key to it.page },
            pageByPostId = pageByPid,
            initialForumPage = initialPage,
        )
    }
    val currentSinglePageState = remember(singlePageModelIndex, singlePageProgressByPageIndex) {
        singlePageProgressByPageIndex[singlePageModelIndex]
    }
    val singlePageLayoutKey = remember(
        readerEntries,
        threadPoll,
        singlePageContentHeightPx,
        readerText,
        readerFontId,
        readerContentWidthFraction,
        convertedContentVersion,
        activeImageGeometrySnapshot,
        readerViewportWidthPx,
    ) {
        listOf(
            readerEntries.size,
            threadPoll,
            readerEntries.firstOrNull()?.key,
            readerEntries.lastOrNull()?.key,
            singlePageContentHeightPx,
            readerText,
            readerFontId,
            readerContentWidthFraction,
            convertedContentVersion,
            activeImageGeometrySnapshot.hashCode(),
            readerViewportWidthPx,
        )
    }

    fun anchorForSinglePageEntry(entry: ThreadReaderSinglePageEntry): ThreadReaderReadingAnchor {
        val topOverlayPx = if (showMenu) with(density) { 96.dp.roundToPx() } else 0
        val bottomOverlayPx = if (showMenu) {
            val hasSinglePageProgress = (currentSinglePageState?.currentPostPageCount ?: 0) > 1
            with(density) {
                (if (hasSinglePageProgress) 116.dp else 72.dp).roundToPx()
            }
        } else {
            0
        }
        return captureSinglePageViewportAnchor(
            page = entry.page,
            viewportHeightPx = singlePageContentHeightPx,
            topOverlayPx = topOverlayPx,
            bottomOverlayPx = bottomOverlayPx,
        )
    }

    fun rememberCurrentSinglePageAnchor(index: Int = singlePageModelIndex) {
        if (!isSinglePageMode) return
        val session = singlePageSession ?: return
        val anchor = singlePageEntries.getOrNull(index)?.let(::anchorForSinglePageEntry) ?: return
        singlePageSession = session.copy(anchor = anchor)
    }

    fun updateSinglePagePosition(index: Int, anchor: ThreadReaderReadingAnchor? = null): Boolean {
        val session = singlePageSession ?: return false
        val entry = session.layoutResult.entries.getOrNull(index) ?: return false
        singlePageSession = session.copy(
            currentPageIndex = index,
            stablePageId = entry.stablePageId(),
            anchor = anchor ?: anchorForSinglePageEntry(entry),
        )
        return true
    }
    if (isSinglePageMode) {
        LaunchedEffect(showMenu, currentSinglePageState?.currentPostPageCount) {
            rememberCurrentSinglePageAnchor()
        }
    }
    LaunchedEffect(
        isSinglePageMode,
        imageGeometryPreflightReady,
        singlePageMeasurementsReady,
        singlePageLayoutKey,
        candidateSinglePageLayoutResult,
    ) {
        if (
            !isSinglePageMode ||
            !imageGeometryPreflightReady ||
            !singlePageMeasurementsReady ||
            candidateSinglePageEntries.isEmpty()
        ) {
            return@LaunchedEffect
        }

        val previous = singlePageSession
        if (previous == null) {
            val first = candidateSinglePageEntries.first()
            singlePageSession = ThreadReaderSinglePageSession(
                layoutResult = candidateSinglePageLayoutResult,
                currentPageIndex = 0,
                stablePageId = first.stablePageId(),
                anchor = anchorForSinglePageEntry(first),
                layoutKey = singlePageLayoutKey,
                generation = 0,
            )
            return@LaunchedEffect
        }
        if (previous.layoutKey == singlePageLayoutKey) return@LaunchedEffect

        val preservedAnchor = previous.anchor
            ?: previous.layoutResult.entries.getOrNull(previous.currentPageIndex)?.let(::anchorForSinglePageEntry)
        val transition = resolveSinglePagePlanTransition(
            previousPages = previous.layoutResult.entries.map { it.page },
            candidatePages = candidateSinglePageEntries.map { it.page },
            previousPageIndex = previous.currentPageIndex,
            previousStablePageId = previous.stablePageId,
            anchor = preservedAnchor,
        ) ?: return@LaunchedEffect
        val resolvedEntry = candidateSinglePageEntries[transition.pageIndex]
        singlePageSession = ThreadReaderSinglePageSession(
            layoutResult = candidateSinglePageLayoutResult,
            currentPageIndex = transition.pageIndex,
            stablePageId = transition.stablePageId,
            anchor = preservedAnchor ?: anchorForSinglePageEntry(resolvedEntry),
            layoutKey = singlePageLayoutKey,
            generation = previous.generation + 1,
        )
        listState.scrollToItem(0)
        debugPerfLog {
            "single_page_plan_commit|generation=${previous.generation + 1}|from=${previous.currentPageIndex}|to=${transition.pageIndex}|stable=${transition.stablePageId}"
        }
    }
    LaunchedEffect(isSinglePageMode, singlePageEntries.size, currentSinglePageState?.currentEntryKey) {
        if (isSinglePageMode) {
            debugPerfLog {
                "single_page_model|entries=${singlePageEntries.size}|current=${currentSinglePageState?.currentEntryKey.orEmpty()}"
            }
        }
    }
    val contentPostEndingAtIndex = remember(readerEntries, progressEntryRangeByPid) {
        buildMap {
            progressEntryRangeByPid.forEach { (postId, range) ->
                readerEntries.getOrNull(range.last)?.post?.let { post ->
                    put(range.last, postId to post)
                }
            }
        }
    }
    fun nearestSinglePageModelIndex(entryIndex: Int): Int {
        if (singlePageEntries.isEmpty()) return 0
        return singlePageEntries
            .withIndex()
            .minByOrNull { (_, entry) -> abs(entry.sourceEntryIndex - entryIndex) }
            ?.index ?: 0
    }

    fun setSinglePageEntryIndex(entryIndex: Int) {
        if (singlePageEntries.isEmpty()) return
        updateSinglePagePosition(
            nearestSinglePageModelIndex(entryIndex).coerceIn(0, singlePageEntries.lastIndex)
        )
    }

    fun moveSinglePage(delta: Int): Boolean {
        allowAdjacentPagePreload = true
        centeredEntry = null
        preserveRestoredProgress = false
        progressCoordinator.noteScrollStarted()
        if (singlePageEntries.isEmpty()) return false
        val currentPosition = singlePageModelIndex.coerceIn(0, singlePageEntries.lastIndex)
        val targetPosition = (currentPosition + delta).coerceIn(0, singlePageEntries.lastIndex)
        if (targetPosition == currentPosition) return false
        updateSinglePagePosition(targetPosition)
        val page = singlePageEntries[targetPosition].page
        debugPerfLog {
            "single_page_turn_commit|from=$currentPosition|to=$targetPosition|post=${page.postId}|postPage=${page.pageIndexInPost + 1}/${page.totalPagesInPost}"
        }
        return true
    }

    fun axisSizeForSinglePage(): Float {
        val raw = if (threadReaderMode == ThreadReaderMode.SINGLE_TTB) {
            readerViewportHeightPx.toFloat()
        } else {
            // The width is not stored separately; the viewport height is a safe fallback until the pointer scope updates it.
            singlePageDragPreviewAxisSizePx
        }
        return raw.coerceAtLeast(1f)
    }

    fun animateSinglePageOffset(
        from: Float,
        to: Float,
        onFinished: () -> Unit = {},
    ) {
        scope.launch {
            singlePageTurnAnimating = true
            animate(
                initialValue = from,
                targetValue = to,
                animationSpec = tween(durationMillis = 220),
            ) { value, _ ->
                singlePageDragPreviewOffsetPx = value
            }
            onFinished()
            singlePageDragPreviewOffsetPx = 0f
            singlePageTurnAnimating = false
        }
    }

    fun animateSinglePageMove(
        delta: Int,
        axisSize: Float = axisSizeForSinglePage(),
        onCommit: () -> Unit = {},
    ) {
        if (delta == 0 || singlePageTurnAnimating) return
        val targetPosition = (singlePageModelIndex + delta).coerceIn(0, singlePageEntries.lastIndex)
        if (targetPosition == singlePageModelIndex) {
            animateSinglePageOffset(singlePageDragPreviewOffsetPx, 0f)
            return
        }
        val physicalDirection = physicalDragForSinglePageDelta(threadReaderMode, delta)
        val targetOffset = physicalDirection * axisSize.coerceAtLeast(1f)
        animateSinglePageOffset(singlePageDragPreviewOffsetPx, targetOffset) {
            val committedEntry = singlePageEntries.getOrNull(targetPosition)?.renderEntry
            committedSinglePageOverlay = committedEntry
            if (moveSinglePage(delta)) {
                onCommit()
            }
        }
    }

    fun isPostHeightStable(postId: Long): Boolean {
        val expectedImageUrls = expectedImageUrlsByPost[postId].orEmpty()
        return expectedImageUrls.isEmpty() || loadedImageUrlsByPost[postId].orEmpty().containsAll(expectedImageUrls)
    }

    fun commitPostHeightIfStable(postId: Long) {
        val measuredHeight = pendingPostHeights[postId] ?: return
        if (isPostHeightStable(postId)) {
            postHeightCache[postId] = measuredHeight
        }
    }

    fun handlePostHeightChanged(post: Post, heightPx: Int) {
        val postId = post.pid.value.toLong()
        pendingPostHeights[postId] = heightPx
        commitPostHeightIfStable(postId)
    }

    fun handlePostImageSuccess(post: Post, imageUrl: String) {
        val postId = post.pid.value.toLong()
        val normalizedUrl = normalizeImageUrl(imageUrl)
        failedImageMessages.remove(normalizedUrl)
        val loadedImageUrls = loadedImageUrlsByPost[postId].orEmpty()
        if (normalizedUrl !in loadedImageUrls) {
            loadedImageUrlsByPost[postId] = loadedImageUrls + normalizedUrl
        }
        commitPostHeightIfStable(postId)
    }

    fun handlePostImageError(imageUrl: String, message: String) {
        val normalizedUrl = normalizeImageUrl(imageUrl)
        failedImageMessages[normalizedUrl] = message
    }

    fun hasPostImageLoaded(postId: Long, imageUrl: String): Boolean {
        return normalizeImageUrl(imageUrl) in loadedImageUrlsByPost[postId].orEmpty()
    }

    fun handlePostImageReload(imageUrl: String) {
        val normalizedUrl = normalizeImageUrl(imageUrl)
        failedImageMessages.remove(normalizedUrl)
        imageRetryKeys[normalizedUrl] = (imageRetryKeys[normalizedUrl] ?: 0) + 1
    }

    fun handleImageHeightChanged(imageUrl: String, heightPx: Int) {
        if (heightPx <= 0) return
        val normalizedUrl = normalizeImageUrl(imageUrl)
        if (imageHeightCache[normalizedUrl] != heightPx) {
            imageHeightCache[normalizedUrl] = heightPx
        }
    }

    fun handleImageAspectRatioChanged(imageUrl: String, aspectRatio: Float) {
        if (aspectRatio <= 0f || !aspectRatio.isFinite()) return
        val normalizedUrl = normalizeImageUrl(imageUrl)
        if (imageAspectRatioCache[normalizedUrl] != aspectRatio) {
            imageAspectRatioCache[normalizedUrl] = aspectRatio
        }
    }

    fun imagePlaceholderAspectRatioFor(post: Post, imageUrl: String): Float {
        val normalizedUrl = normalizeImageUrl(imageUrl)
        imageAspectRatioCache[normalizedUrl]?.let { return it }

        val postRatios = expectedImageUrlsByPost[post.pid.value.toLong()]
            .orEmpty()
            .mapNotNull(imageAspectRatioCache::get)
        if (postRatios.isNotEmpty()) {
            return postRatios.average().toFloat().coerceIn(0.6f, 3.2f)
        }

        val threadRatios = imageAspectRatioCache.values.toList()
        if (threadRatios.isNotEmpty()) {
            return threadRatios.average().toFloat().coerceIn(0.6f, 3.2f)
        }

        return 1.35f
    }

    // Back, scroll-idle and lifecycle callbacks can outlive the projection that registered them.
    val currentReaderEntries by rememberUpdatedState(readerEntries)

    /** Build a reading history snapshot from current scroll state (does NOT save) */
    fun buildHistory(): ThreadReadingHistory? {
        val entries = currentReaderEntries
        if (posts.isEmpty() || entries.isEmpty()) return null
        val position = if (isSinglePageMode) {
            val session = singlePageSession ?: return null
            val index = session.currentPageIndex
            val pageEntry = session.layoutResult.entries.getOrNull(index) ?: return null
            singlePageHistoryPosition(
                pageEntry, session.layoutResult.entries, singlePageProgressByPageIndex[index],
                anchorForSinglePageEntry(pageEntry),
            )
        } else {
            scrollHistoryPosition(
                entries, listState.layoutInfo, listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset,
            ) ?: return null
        }
        val centerReaderEntry = position.entry
        val centerPost = centerReaderEntry.post
        val postPage = position.forumPage ?: pageByPid[centerPost.pid.value.toLong()] ?: initialPage
        val forumInfo = threadForum
        Logger.i("ThreadReaderScreen", "$title : ${coverUrl?.let(::imageSourceForDiagnostics)}")
        return ThreadReadingHistory(
            threadType = threadType,
            threadName = threadInfo?.title ?: title,
            threadId = tid,
            threadCover = coverUrl,
            lastUpdatedTime = loadedPostsByPage[1]
                ?.firstOrNull { it.isFirst }
                ?.let { it.lastEditedTime()?.epochMillisOrNull() ?: it.timeCreate.epochMillisOrNull() },
            forumName = forumInfo?.name,
            forumId = forumInfo?.fid,
            authorId = authorId,
            page = postPage,
            postId = centerPost.pid,
            floorAuthor = centerPost.author.uid,
            imageSource = centerReaderEntry.imageSource,
            imageOccurrence = centerReaderEntry.imageOccurrence,
            postTitle = centerPost.title,
            anchorPostId = centerPost.pid.value.toLong(),
            anchorPostRatio = position.postRatio,
            anchorBlockId = position.blockId,
            anchorBlockType = centerReaderEntry.anchorBlockType,
            anchorBlockRatio = position.blockRatio,
            globalScrollY = null,
            viewportHeight = position.viewportHeight,
            firstVisibleItemIndex = position.firstIndex,
            firstVisibleItemOffset = position.offset,
            historyOrigin = threadHistoryOrigin,
            lastVisitTime = currentTimeMillis()
        )
    }

    fun visibleAnchorEntryIndex(): Int? = centeredReaderEntryIndex(listState.layoutInfo, readerEntries)

    fun canWriteReadingState(): Boolean {
        return canPersistReadingState && !preserveRestoredProgress && !isRestoringSavedPosition
    }

    fun progressUpdateForVisiblePost(
        postId: Long,
        visibleItems: List<LazyListItemInfo>,
        visibleByIndex: Map<Int, LazyListItemInfo>,
        viewportTop: Int,
        viewportBottom: Int,
        allowPassedShortPost: Boolean,
    ): ChapterStateRepository.ProgressUpdate? {
        val range = progressEntryRangeByPid[postId] ?: return null
        if (visibleItems.any { it.index in range && readerEntries.getOrNull(it.index)?.key != it.key }) return null
        val visibleItem = visibleItems.firstOrNull { it.index in range } ?: return null
        val knownHeights = range.mapNotNull { index ->
            val entry = readerEntries.getOrNull(index) ?: return@mapNotNull null
            progressCoordinator.itemHeight(entry.key) ?: visibleByIndex[index]?.size
        }
        val estimatedHeight = knownHeights.average().toInt().coerceAtLeast(1)
        var totalHeight = 0
        var heightBeforeVisibleItem = 0
        for (index in range) {
            val entry = readerEntries.getOrNull(index) ?: return null
            val height = progressCoordinator.itemHeight(entry.key)
                ?: visibleByIndex[index]?.size
                ?: estimatedHeight
            if (index < visibleItem.index) heightBeforeVisibleItem += height
            totalHeight += height
        }
        val post = readerEntries[range.first].post
        val geometry = ReaderProgressGeometry(
            postId = postId,
            title = post.title,
            top = visibleItem.offset - heightBeforeVisibleItem,
            bottom = visibleItem.offset - heightBeforeVisibleItem + totalHeight,
        )
        val result = calculateReaderProgress(
            geometry = geometry,
            viewportTop = viewportTop,
            viewportBottom = viewportBottom,
            allowPassedShortPost = allowPassedShortPost,
        ) ?: return null
        if (progressCoordinator.isRead(postId)) return null
        return progressCoordinator.update(
            postId = postId,
            title = post.title.ifBlank { i18n("（無標題）") },
            progressPercent = result.progressPercent,
            read = result.read,
        )
    }

    fun currentChapterUpdates(): List<ChapterStateRepository.ProgressUpdate> {
        if (posts.isEmpty() || readerEntries.isEmpty()) return emptyList()
        if (isSinglePageMode) {
            val currentIndex = singlePageSession?.currentPageIndex ?: return emptyList()
            val pageState = singlePageProgressByPageIndex[currentIndex] ?: return emptyList()
            val entry = singlePageSession?.layoutResult?.entries?.getOrNull(currentIndex)?.sourceEntry
                ?: return emptyList()
            if (progressCoordinator.isRead(pageState.currentPostId)) return emptyList()
            val progressPercent = ((pageState.currentPostPageIndex + 1).toFloat() /
                pageState.currentPostPageCount.toFloat() * 100f).toInt().coerceIn(1, 100)
            return listOfNotNull(
                progressCoordinator.update(
                    postId = pageState.currentPostId,
                    title = entry.post.title.ifBlank { i18n("（無標題）") },
                    progressPercent = progressPercent,
                    read = progressPercent >= 100,
                    lastPageIndex = pageState.currentPostPageIndex,
                    totalPages = pageState.currentPostPageCount,
                )
            )
        }
        val layoutInfo = listState.layoutInfo
        val visibleItems = layoutInfo.visibleItemsInfo
        if (visibleItems.isEmpty()) return emptyList()

        val viewportTop = layoutInfo.viewportStartOffset + layoutInfo.beforeContentPadding
        val viewportBottom = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding
        val visibleByIndex = visibleItems.associateBy { it.index }
        val candidatePostIds = LinkedHashSet<Long>()
        visibleItems.forEach { item ->
            val entry = readerEntries.getOrNull(item.index)?.takeIf { it.key == item.key } ?: return@forEach
            val postId = entry.post.pid.value.toLong()
            val range = progressEntryRangeByPid[postId] ?: return@forEach
            if (item.index in range) candidatePostIds += postId
        }

        return candidatePostIds.mapNotNull { postId ->
            progressUpdateForVisiblePost(
                postId = postId,
                visibleItems = visibleItems,
                visibleByIndex = visibleByIndex,
                viewportTop = viewportTop,
                viewportBottom = viewportBottom,
                allowPassedShortPost = false,
            )
        }
    }

    fun captureCurrentReadingSnapshot(): ReaderPersistenceSnapshot? {
        if (!canWriteReadingState()) return null
        val history = runCatching(::buildHistory)
            .onFailure { error ->
                Logger.w("ThreadReaderScreen", "Failed to build reading history snapshot tid=${tid.value}", error)
                debugPerfLog { "history_build_error|${error::class.simpleName}|${error.message.orEmpty()}" }
            }
            .getOrNull()
        val progressUpdates = runCatching(::currentChapterUpdates)
            .onFailure { error ->
                Logger.w("ThreadReaderScreen", "Failed to build chapter progress updates tid=${tid.value}", error)
                debugPerfLog { "progress_build_error|${error::class.simpleName}|${error.message.orEmpty()}" }
            }
            .getOrDefault(emptyList())
        val snapshot = if (history != null || progressUpdates.isNotEmpty()) {
            ReaderPersistenceSnapshot(history, progressUpdates, progressCoordinator.crossedRevision).also { lastReadingSnapshot = it }
        } else {
            val revision = progressCoordinator.crossedRevision
            lastReadingSnapshot?.copy(crossedRevision = revision)
                ?: if (progressCoordinator.hasPendingCrossings()) {
                    ReaderPersistenceSnapshot(null, emptyList(), revision)
                } else null
        }
        debugPerfLog {
            "capture_reading_state|mode=$threadReaderMode|history=${history != null}|progressUpdates=${progressUpdates.size}"
        }
        return snapshot
    }

    // All callers, including a retained back handler, capture through this same current projection.
    val captureLatest by rememberUpdatedState(
        @DontMemoize { captureCurrentReadingSnapshot() }
    )
    val snapshotWriter = remember(
        readHistoryRepo, progressCoordinator, catalogTagId, catalogTagName, catalogTagPage,
        catalogRssSubscriptionId, catalogRssTitle, catalogRssQuery, catalogRssPage,
    ) {
        ReaderSnapshotWriter(
            readHistoryRepo, progressCoordinator, catalogTagId, catalogTagName, catalogTagPage,
            catalogRssSubscriptionId, catalogRssTitle, catalogRssQuery, catalogRssPage,
            currentCover = { coverUrl },
        )
    }
    val persistenceScope = remember(snapshotWriter) {
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
    val persistenceCoordinator = remember(snapshotWriter, persistenceScope) {
        ThreadReaderLatestSnapshotPersistenceCoordinator(
            scope = persistenceScope,
            quietPeriodMillis = 1_000L,
            semanticKey = ReaderPersistenceSnapshot::semanticKey,
            persist = snapshotWriter::persist,
        )
    }

    suspend fun persistCurrentReadingState(flush: Boolean = false) {
        captureLatest()?.let { persistenceCoordinator.submit(it) }
        if (flush) persistenceCoordinator.flush()
    }

    fun currentVisiblePageForAction(): Int {
        if (isSinglePageMode) {
            val session = singlePageSession ?: return initialPage
            val currentEntry = session.layoutResult.entries.getOrNull(session.currentPageIndex)?.sourceEntry
                ?: return initialPage
            return pageByPid[currentEntry.post.pid.value.toLong()] ?: initialPage
        }
        val currentIndex = visibleAnchorEntryIndex() ?: listState.firstVisibleItemIndex
        val currentEntry = readerEntries.getOrNull(currentIndex) ?: return initialPage
        return pageByPid[currentEntry.post.pid.value.toLong()] ?: initialPage
    }

    fun isMeaningfulLastLoadedBoundaryForUpdateWarning(currentPage: Int): Boolean {
        if (currentPage != totalPages) return false
        if (!isSinglePageMode) return true
        return singlePageEntries.isNotEmpty() &&
            singlePageModelIndex == singlePageEntries.lastIndex &&
            currentSinglePageState?.forumPage == totalPages
    }

    val lastPageHasUpdate by remember(totalPages, tid, authorId, downloadQueue) {
        derivedStateOf(structuralEqualityPolicy()) {
            threadDownloadEntries.any { (key, entry) ->
                key.page == totalPages && entry.status == DownloadStatus.UpdateAvailable
            }
        }
    }
    LaunchedEffect(
        loadedPages,
        totalPages,
        tid,
        authorId,
        isSinglePageMode,
        readerEntries,
        singlePageEntries,
        singlePageModelIndex,
        currentSinglePageState?.forumPage,
        lastPageHasUpdate,
        dismissedUpdateWarningPages,
    ) {
        if (totalPages in dismissedUpdateWarningPages || !lastPageHasUpdate) {
            showDownloadedLastPageWarning = false
            return@LaunchedEffect
        }
        snapshotFlow { isMeaningfulLastLoadedBoundaryForUpdateWarning(currentVisiblePageForAction()) }
            .collect { showDownloadedLastPageWarning = it }
    }

    val downloadedPages by remember(tid, authorId, downloadQueue) {
        derivedStateOf(structuralEqualityPolicy()) {
            threadDownloadEntries.mapNotNullTo(mutableSetOf()) { (key, entry) ->
                key.page.takeIf { entry.status == DownloadStatus.Downloaded }
            }
        }
    }
    LaunchedEffect(downloadedPages, tid, authorId) {
        val previous = observedDownloadedPages
        if (previous != null) {
            val newlyDownloaded = (downloadedPages - previous).minOrNull()
            if (newlyDownloaded != null) {
                feedbackController.post(i18n("下載完成：第 {} 頁", newlyDownloaded))
            }
        }
        observedDownloadedPages = downloadedPages
    }

    fun anchorIndexForPost(postId: Long, last: Boolean): Int? {
        var foundIndex: Int? = null
        readerEntries.forEachIndexed { index, entry ->
            if (entry.isScrollAnchor && entry.post.pid.value.toLong() == postId) {
                if (!last) return index
                foundIndex = index
            }
        }
        return foundIndex
    }

    suspend fun scrollToChapterTarget(index: Int, pid: Long) {
        centeredEntry = null
        preserveRestoredProgress = false
        val progressPercent = progressCoordinator.chapterStates.value[pid]
            ?.progressPercent
            ?.takeIf { it in 1..99 }
            ?: 0
        if (progressPercent <= 0) {
            if (isSinglePageMode) {
                setSinglePageEntryIndex(index)
            }
            listState.scrollToItem(index)
            return
        }

        val range = progressEntryRangeByPid[pid]
        if (range == null) {
            if (isSinglePageMode) {
                setSinglePageEntryIndex(index)
            }
            listState.scrollToItem(index)
            return
        }
        val entryCount = (range.last - range.first + 1).coerceAtLeast(1)
        val targetProgress = (progressPercent / 100f) * entryCount
        val targetEntryOffset = targetProgress.toInt().coerceIn(0, entryCount - 1)
        val targetIndex = (range.first + targetEntryOffset).coerceIn(range.first, range.last)
        val intraEntryProgress = (targetProgress - targetEntryOffset).coerceIn(0f, 0.95f)

        if (isSinglePageMode) {
            setSinglePageEntryIndex(targetIndex)
            listState.scrollToItem(0)
            return
        }
        listState.scrollToItem(0)
        withFrameNanos { }
        val itemHeight = listState.layoutInfo.visibleItemsInfo
            .firstOrNull { it.index == targetIndex }
            ?.size
            ?: 0
        val offset = (itemHeight * intraEntryProgress).toInt().coerceAtLeast(0)
        listState.scrollToItem(targetIndex, offset)
    }

    fun pageEdgeAnchorIndex(currentEntry: ReaderListEntry, pointsDown: Boolean): Int? {
        val currentPage = pageByPid[currentEntry.post.pid.value.toLong()] ?: return null
        val postBounds = pageIndexBounds[currentPage] ?: return null
        val targetPost = posts.getOrNull(if (pointsDown) postBounds.last else postBounds.first) ?: return null
        return anchorIndexForPost(targetPost.pid.value.toLong(), last = pointsDown)
    }

    fun postEdgeAnchorIndex(currentIndex: Int, currentEntry: ReaderListEntry, pointsDown: Boolean): Int? {
        val currentPostId = currentEntry.post.pid.value.toLong()
        val currentFirst = anchorIndexForPost(currentPostId, last = false) ?: currentIndex
        val currentLast = anchorIndexForPost(currentPostId, last = true) ?: currentIndex

        return if (pointsDown) {
            if (currentIndex < currentLast) {
                currentLast
            } else {
                posts.getOrNull(currentEntry.postIndex + 1)
                    ?.let { anchorIndexForPost(it.pid.value.toLong(), last = false) }
                    ?: currentLast
            }
        } else {
            val currentOffset = listState.firstVisibleItemScrollOffset
            if (currentIndex > currentFirst || currentOffset > 24) {
                currentFirst
            } else {
                posts.getOrNull(currentEntry.postIndex - 1)
                    ?.let { anchorIndexForPost(it.pid.value.toLong(), last = false) }
                    ?: currentFirst
            }
        }
    }

    fun scrollJumpTargetIndex(): Int? {
        val currentIndex = visibleAnchorEntryIndex() ?: return null
        val currentEntry = readerEntries.getOrNull(currentIndex) ?: return null
        return when (scrollButtonJumpTarget) {
            ReaderScrollButtonJumpTarget.PAGE_EDGE -> pageEdgeAnchorIndex(currentEntry, scrollJumpButtonPointsDown)
            ReaderScrollButtonJumpTarget.POST_EDGE -> postEdgeAnchorIndex(
                currentIndex,
                currentEntry,
                scrollJumpButtonPointsDown
            )
        }
    }

    fun saveCurrentHistoryAndPop() {
        if (!canWriteReadingState()) {
            navigator.pop()
            return
        }
        scope.launch {
            persistCurrentReadingState(flush = true)
            navigator.pop()
        }
    }

    fun applySelectedCover(imageUrl: String) {
        val resolvedCoverUrl = resolveValidCoverUrl(imageUrl) ?: return
        manualCoverUrlOverride = resolvedCoverUrl
        coverUrl = resolvedCoverUrl
        scope.launch {
            contentCoverRepository.setManualCover(coverKey, resolvedCoverUrl)
            val snapshot = captureLatest()
            if (snapshot?.history != null) {
                val updated = snapshot.copy(history = snapshot.history.copy(threadCover = resolvedCoverUrl))
                lastReadingSnapshot = updated
                persistenceCoordinator.submit(updated.copy(includeCatalog = false))
                persistenceCoordinator.flush()
            }
            try {
                favoriteRepository.syncFavoriteMetadata(favoriteTarget(coverOverride = resolvedCoverUrl))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Logger.w(
                    "ThreadReaderScreen",
                    "Failed to sync favorite metadata after cover selection tid=${tid.value}",
                    error
                )
            }
            feedbackController.post(i18n("已設為封面"))
        }
    }

    fun applySelectedCatalogCover(imageUrl: String) {
        val key = catalogCoverKey ?: return
        val savedMessage = catalogCoverSavedMessage ?: return
        val resolvedCoverUrl = resolveValidCoverUrl(imageUrl) ?: return
        scope.launch {
            val saved = contentCoverRepository.setManualCover(key, resolvedCoverUrl)
            if (saved) {
                feedbackController.post(savedMessage)
            }
        }
    }

    val pageLoader = remember(
        tid, threadType, authorId, initialPage, targetPid, offlineOnly, offlinePage, fromModeSwitch,
        catalogTagId, catalogRssSubscriptionId, openingImage, threadHistoryOrigin,
        readHistoryRepo, downloadRepository, threadRepository,
    ) {
        TextReaderPageLoader(
            tid, threadType, authorId, initialPage, targetPid, offlineOnly, offlinePage, fromModeSwitch,
            catalogTagId, catalogRssSubscriptionId, openingImage, threadHistoryOrigin,
            readHistoryRepo, downloadRepository, threadRepository,
        )
    }

    suspend fun loadPage(
        page: Int,
        forceRefresh: Boolean = false,
        autoTriggered: Boolean = false,
        initialResult: YamiboResult<ThreadPage>? = null,
        openingProjection: ReaderPostsProjection? = null,
    ): Boolean {
        if (!forceRefresh && page in loadedPages) {
            if (state is ReaderState.Loading) state = ReaderState.Success
            return true
        }
        isLoadingNextPage = true
        var loadSucceeded = false

        fun showPageError(message: String) {
            state = ReaderState.Error(message, retryPage = page.takeIf { initialResult == null }, forceRefresh = forceRefresh)
        }

        fun markPageLoadSucceeded() {
            if (state is ReaderState.Loading || page == initialPage || page == 1) {
                state = ReaderState.Success
            }
        }

        suspend fun updatePage(result: ThreadPage) {
            if (!prepareReaderPosts(page, result.posts, openingProjection)) return
            totalPages = result.pagination.totalPages
            loadedPageSnapshots = loadedPageSnapshots + (page to result)
            failedAutoLoadPages.remove(page)
            currentThreadPage = result
            markPageLoadSucceeded()
        }

        try {
            if (forceRefresh && !offlineOnly) {
                when (val result = threadRepository.fetchThread(tid, authorId, page)
                    .validatedThreadPage(tid, page = page, authorId = authorId)) {
                    is YamiboResult.Success -> {
                        updatePage(pageLoader.displayPage(result.value, refresh = true))
                        loadSucceeded = true
                    }

                    else -> {
                        feedbackController.post(i18n("刷新失敗: {}，嘗試讀取緩存", i18n(errorMessages.resolve(result))))
                        val cached = withContext(Dispatchers.Default) { pageLoader.cachedPage(page) }
                        if (cached != null) {
                            updatePage(pageLoader.displayPage(cached, cacheOnly = true))
                            loadSucceeded = true
                        } else if (state is ReaderState.Loading || page == initialPage || page == 1) {
                            showPageError(i18n(errorMessages.resolve(result)))
                        }
                    }
                }
            } else {
                val result = initialResult ?: withContext(Dispatchers.Default) { pageLoader.readPage(page) }
                when (result) {
                    is YamiboResult.Success -> {
                        updatePage(result.value)
                        loadSucceeded = true
                    }

                    else -> {
                        val message = if (offlineOnly) i18n("這一頁尚未下載") else i18n(errorMessages.resolve(result))
                        if (state is ReaderState.Loading || posts.isEmpty() || (!offlineOnly && (page == initialPage || page == 1))) {
                            showPageError(message)
                        } else if (offlineOnly && autoTriggered) {
                            failedAutoLoadPages[page] = message
                        } else {
                            if (autoTriggered) failedAutoLoadPages[page] = message
                            feedbackController.post(if (offlineOnly) message else i18n("載入失敗: {}", message))
                        }
                    }
                }
            }
            return loadSucceeded
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Logger.w("ThreadReaderScreen", "Failed to load reader page", error)
            if (state is ReaderState.Loading || posts.isEmpty()) showPageError(i18n("載入失敗，請重試"))
            else feedbackController.post(i18n("載入失敗，請重試"))
            return false
        } finally {
            isLoadingNextPage = false
        }
    }

    refreshThreadAfterVote = {
        val pagesToRefresh = loadedPages.ifEmpty { setOf(currentPageFetching) }.toList()
        pagesToRefresh.forEach { page ->
            loadPage(page, forceRefresh = true)
        }
    }

    val handleEdit = rememberPostEditor(currentThreadPage.takeUnless { offlineOnly }) { pid ->
        val id = pid.value.toLong()
        val page = pageByPid[id] ?: return@rememberPostEditor
        postHeightCache.remove(id)
        loadPage(page, forceRefresh = true)
    }

    suspend fun fallbackNearestPost(targetPidLong: Long, fallbackPage: Int) {
        if (posts.isEmpty() || state is ReaderState.Error) return
        var targetPage = fallbackPage
        val maxPid = posts.maxOfOrNull { it.pid.value.toLong() } ?: return
        val minPid = posts.minOfOrNull { it.pid.value.toLong() } ?: return

        if (targetPidLong > maxPid && targetPage < totalPages) {
            targetPage++
            if (targetPage !in loadedPages) loadPage(targetPage)
        } else if (targetPidLong < minPid && targetPage > 1) {
            targetPage--
            if (targetPage !in loadedPages) loadPage(targetPage)
        }

        val nearestIndex =
            posts.indices.minByOrNull { abs(posts[it].pid.value.toLong() - targetPidLong) } ?: -1
        if (nearestIndex >= 0) {
            val nearestPost = posts[nearestIndex]
            val entryIndex = entryIndexByPid[nearestPost.pid.value.toLong()] ?: nearestIndex
            if (isSinglePageMode) {
                setSinglePageEntryIndex(entryIndex)
                listState.scrollToItem(0)
            } else {
                listState.scrollToItem(entryIndex)
            }
            hasRestoredPosition = true
            if (nearestPost.pid.value.toLong() != targetPidLong) {
                feedbackController.post(i18n("找不到指定的樓層，已跳轉至最接近的樓層"))
            }
        }
    }

    suspend fun restoreSavedListOffset(index: Int, offset: Int) {
        if (isSinglePageMode) {
            setSinglePageEntryIndex(index)
            listState.scrollToItem(0)
            return
        }
        listState.scrollToItem(index, offset)
        withFrameNanos { }
        delay(120.milliseconds)
        listState.scrollToItem(index, offset)
        delay(300.milliseconds)
        listState.scrollToItem(index, offset)
    }

    suspend fun restoreEntryPosition(index: Int, ratio: Float?) {
        if (isSinglePageMode) {
            setSinglePageEntryIndex(index)
            listState.scrollToItem(0)
            return
        }
        listState.scrollToItem(index)
        if (ratio == null) return
        val layout = listState.layoutInfo
        val item = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return
        val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
        listState.scrollBy(item.offset + item.size * ratio.coerceIn(0f, 1f) - center)
        centeredEntry = readerEntries[index].key to ratio.coerceIn(0f, 1f)
    }

    suspend fun restoreSavedPosition(savedPosition: ThreadReadingHistory) {
        val target = readerRestoreTarget(
            savedPosition, readerEntries, entryIndexByPid, singlePageEntries.takeIf { isSinglePageMode },
        )
        when (target) {
            is ReaderRestoreTarget.Page -> {
                updateSinglePagePosition(target.index)
                listState.scrollToItem(0)
                debugPerfLog {
                    "single_page_restore|post=${savedPosition.anchorPostId}|block=${savedPosition.anchorBlockId.orEmpty()}|blockRatio=${savedPosition.anchorBlockRatio}|postRatio=${savedPosition.anchorPostRatio}|index=${target.index}"
                }
            }
            is ReaderRestoreTarget.Offset -> restoreSavedListOffset(target.index, target.offset)
            is ReaderRestoreTarget.Entry -> restoreEntryPosition(target.index, target.ratio)
            ReaderRestoreTarget.Nearest -> fallbackNearestPost(savedPosition.anchorPostId, savedPosition.page)
            null -> Unit
        }
    }

    // Each page occupies a contiguous run of posts, including their banners and separators.
    val seekRanges = remember(pageIndexBounds, posts, entryIndexByPid, readerEntries.size) {
        pageIndexBounds.mapValues { (_, bounds) ->
            val first = entryIndexByPid.getValue(posts[bounds.first].pid.value.toLong())
            val nextPost = posts.getOrNull(bounds.last + 1)
            val end = nextPost?.let { entryIndexByPid.getValue(it.pid.value.toLong()) } ?: readerEntries.size
            first until end
        }
    }
    val latestSeekRanges by rememberUpdatedState(seekRanges)
    suspend fun seekReader(fraction: Float) {
        centeredEntry = null
        preserveRestoredProgress = false
        val position = fraction.coerceIn(0f, 1f) * totalPages.coerceAtLeast(1)
        val page = (position.toInt() + 1).coerceIn(1, totalPages.coerceAtLeast(1))
        if (!loadPage(page)) return
        val range = withTimeoutOrNull(5_000.milliseconds) {
            snapshotFlow { latestSeekRanges[page] }.first { it != null && !it.isEmpty() }
        } ?: return
        val withinPage = if (fraction >= 1f) 1f else position % 1f
        val count = range.last - range.first + 1
        val index = range.first + (withinPage * count).toInt().coerceIn(0, count - 1)
        if (isSinglePageMode) setSinglePageEntryIndex(index)
        listState.scrollToItem(if (isSinglePageMode) 0 else index)
    }
    StatusBarScrollToTop { seekReader(0f) }

    // A prepended page or decoded image can shift a saved paragraph after its first layout.
    centeredEntry?.takeUnless { isSinglePageMode }?.let { (key, ratio) ->
        LaunchedEffect(key, ratio, readerEntries) {
            val index = readerEntries.indexOfFirst { it.key == key }
            if (index < 0) return@LaunchedEffect
            val anchorPage = pageByPid[readerEntries[index].post.pid.value.toLong()]
            val checkedAdjacent = mutableSetOf<Int>()
            snapshotFlow {
                val layout = listState.layoutInfo
                val item = layout.visibleItemsInfo.firstOrNull { it.key == key }
                if (item == null) null else {
                    val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
                    val delta = item.offset + item.size * ratio - center
                    when {
                        delta < -1f && (listState.canScrollBackward || offlineOnly) -> delta
                        delta > 1f && (listState.canScrollForward || offlineOnly) -> delta
                        else -> 0f
                    }
                }
            }.collect { delta ->
                if (centeredEntry?.first != key) return@collect
                if (listState.isScrollInProgress) {
                    centeredEntry = null
                    return@collect
                }
                if (delta == null) listState.scrollToItem(index)
                else if (delta != 0f) {
                    val consumed = listState.scrollBy(delta)
                    // A paragraph near either edge can need the adjacent downloaded page to reach the center.
                    if (offlineOnly && anchorPage != null && abs(delta - consumed) > 1f && centeredEntry?.first == key) {
                        preserveRestoredProgress = true
                        val adjacent = anchorPage + if (delta < 0f) -1 else 1
                        if (adjacent in 1..totalPages && adjacent !in loadedPages && checkedAdjacent.add(adjacent)) {
                            val page = withContext(Dispatchers.Default) { pageLoader.downloadedPage(adjacent) } ?: return@collect
                            if (centeredEntry?.first == key && adjacent !in loadedPages) {
                                loadPage(adjacent, initialResult = YamiboResult.Success(page))
                            }
                        }
                    }
                }
            }
        }
    }

    fun stageSavedPosition(history: ThreadReadingHistory?) {
        if (history != null && history.imageSource == null) {
            val split = when (history.anchorBlockId) {
                SCROLL_POST_BODY, SCROLL_POST_FOOTER -> true
                null -> false
                else -> null
            }
            if (split != null && restoredSectionLayouts[history.anchorPostId] != split) {
                restoredSectionLayouts = restoredSectionLayouts + (history.anchorPostId to split)
            }
        }
        pendingSavedPosition = history
    }

    suspend fun openReader(
        reuseLoadedPages: Boolean = false,
        prepareOpeningSinglePageBodies: Boolean = false,
    ) {
        val previouslyWritable = canPersistReadingState
        val previousPending = pendingSavedPosition
        var opened = false
        try {
            if (reuseLoadedPages) {
                centeredEntry = null
                pendingSavedPosition = null
                canPersistReadingState = false
            }
            val firstPage = loadedPostsByPage.isEmpty()
            val coldOpening = firstPage && !reuseLoadedPages && prepareOpeningSinglePageBodies &&
                singlePagePlanningCache.normalizedBlockCacheSize == 0
            val visiblePages = if (reuseLoadedPages) loadedPageSnapshots else emptyMap()
            val visiblePostPages = if (reuseLoadedPages) pageByPid else emptyMap()
            val (start, result, projection) = withContext(Dispatchers.Default) {
                val (opening, response) = pageLoader.readOpeningPage(visiblePages, visiblePostPages)
                val prepared = if (firstPage && response is YamiboResult.Success) {
                    val singlePage = novelSettingsRepository.threadReaderMode.getValue() != ThreadReaderMode.SCROLL_CONTINUOUS
                    chineseConversionRepository.projectReaderPosts(
                        mapOf(opening.pageNumber(initialPage) to response.value.posts),
                        chineseConversionRepository.currentMode.value,
                        emptyMap(),
                        retainNormalizedBlocks = singlePage,
                        prepareOpeningSinglePageBodies = coldOpening && singlePage &&
                            response.value.posts.size <= DEFAULT_NORMALIZED_BLOCK_CAPACITY,
                        openingScrollPostId = if (coldOpening && !singlePage) {
                            opening.history?.anchorPostId ?: targetPid?.value?.toLong()
                                ?: response.value.posts.firstOrNull()?.pid?.value?.toLong()
                        } else null,
                    )
                } else null
                Triple(opening, response, prepared)
            }
            if (coldOpening && projection != null && singlePagePlanningMetrics == null && isSinglePageMode &&
                projection.posts.size <= DEFAULT_NORMALIZED_BLOCK_CAPACITY
            ) {
                singlePagePlanningCache.prepareOpeningText(
                    platformContext, density, textMeasurer, projection.newlyParsedBlocks,
                )
            }
            if (!reuseLoadedPages) preserveRestoredProgress = start.preserveUntilMoved
            val saved = start.history
            if (saved != null) {
                pendingTargetPid = null
                if (!reuseLoadedPages) stageSavedPosition(saved)
                imageGeometryPriorityPostId = saved.anchorPostId
                saved.threadCover?.let { cover ->
                    coverUrl = canonicalCover?.resolvedUrl ?: cover
                    restoredCover = cover
                }
            }
            hasResolvedInitialHistoryLookup = true
            opened = loadPage(start.pageNumber(initialPage), initialResult = result, openingProjection = projection)
            if (reuseLoadedPages && (opened || state is ReaderState.Error)) {
                preserveRestoredProgress = start.preserveUntilMoved
                stageSavedPosition(saved)
            }
            // Same-thread links reuse this reader. Its old posts are still visible until
            // the requested page is ready and must not trigger nearest-post fallback.
            if (saved == null && opened) {
                if (targetPid != null) {
                    pendingTargetPid = targetPid.value.toLong()
                } else {
                    hasRestoredPosition = true
                    canPersistReadingState = true
                }
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Logger.w("ThreadReaderScreen", "Failed to load initial reader page", error)
            hasResolvedInitialHistoryLookup = true
            state = ReaderState.Error(i18n("載入失敗，請重試"))
        } finally {
            // A failed adjacent-page read can leave the previous page on screen.
            if (reuseLoadedPages && !opened && state == ReaderState.Success) {
                pendingSavedPosition = previousPending
                canPersistReadingState = previouslyWritable
            }
        }
    }

    // Navigation keeps covered readers composed. A fresh mode selection can return to this exact route.
    val lastModeSwitch = remember(tid, initialPage, targetPid) { mutableStateOf(modeSwitchRequest) }
    if (modeSwitchRequest != null) SideEffect { lastModeSwitch.value = modeSwitchRequest }
    LaunchedEffect(tid, initialPage, targetPid, lastModeSwitch.value) {
        openReader(
            reuseLoadedPages = modeSwitchRequest != null && loadedPages.isNotEmpty(),
            prepareOpeningSinglePageBodies = true,
        )
    }

    // Dispatch the opening page before the independent bookmark and favorite queries.
    LaunchedEffect(tid) { reloadPostBookMarks() }
    ThreadFavoriteEffect(tid, threadType, authorId, favoriteActions.refreshToken) {
        isFavorited = it
    }

    val anchorEntriesReady = pendingSavedPosition?.anchorPostId?.let { pid ->
        pid !in entryIndexByPid || preparedBodies.containsKey(pid)
    } ?: true
    LaunchedEffect(state, readerEntries, singlePageEntries, pendingSavedPosition, anchorEntriesReady) {
        val savedPosition = pendingSavedPosition ?: return@LaunchedEffect
        if (state != ReaderState.Success || readerEntries.isEmpty() || !anchorEntriesReady) return@LaunchedEffect
        if (isSinglePageMode && singlePageEntries.isEmpty()) return@LaunchedEffect

        isRestoringSavedPosition = true
        try {
            restoreSavedPosition(savedPosition)
            hasRestoredPosition = true
            canPersistReadingState = true
            pendingSavedPosition = null
        } finally {
            isRestoringSavedPosition = false
        }
    }

    // The scroll list can have an extra footer before this position. Keep the old row's key
    // across the mode change instead of interpreting its index in the new list.
    val (priorScrollItemKey, priorScrollOffset) = remember(isSinglePageMode) {
        val layout = listState.layoutInfo
        val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
        val image = layout.visibleItemsInfo.firstOrNull {
            it.contentType == "thread_post_image_segment" && center in it.offset until it.offset + it.size
        }
        val first = layout.visibleItemsInfo.firstOrNull { it.index == listState.firstVisibleItemIndex }
        val offset = (first?.key as? String)?.let { it to listState.firstVisibleItemScrollOffset }
        ((image ?: first)?.key as? String) to offset
    }
    val hasPagePlan = singlePageEntries.isNotEmpty()
    var interruptedScroll by remember(tid, targetPid) { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(threadReaderMode, state, readerEntries, hasPagePlan) {
        val previousMode = previousThreadReaderMode
        if (previousMode == threadReaderMode) {
            if (!isSinglePageMode) {
                val (key, offset) = interruptedScroll ?: return@LaunchedEffect
                val index = readerEntries.indexOfFirst { it.key == key }
                if (index >= 0) listState.scrollToItem(index, offset)
                interruptedScroll = null
            }
            return@LaunchedEffect
        }
        if (state != ReaderState.Success || readerEntries.isEmpty()) {
            previousThreadReaderMode = threadReaderMode
            return@LaunchedEffect
        }

        if (previousMode == ThreadReaderMode.SCROLL_CONTINUOUS && isSinglePageMode) {
            // Use an existing plan immediately so its anchor follows any subsequent reflow.
            // Only the first plan needs a wait. A quick switch back must restore the scroll row.
            if (!hasPagePlan) {
                if (interruptedScroll == null) interruptedScroll = priorScrollOffset
                return@LaunchedEffect
            }
            interruptedScroll = null
            val source = readerEntries.indexOfFirst { it.key == priorScrollItemKey }.takeIf { it >= 0 }
                ?: readerEntries.indexOfFirst { it.key == priorScrollItemKey?.removeSuffix("-footer") }.takeIf { it >= 0 }
            val image = source?.let(readerEntries::get)?.takeIf { it.anchorBlockType == "Image" }
            val pageIndex = image?.let { singlePageEntries.pageContainingImage(it) } ?: -1
            if (pageIndex >= 0) updateSinglePagePosition(pageIndex)
            else setSinglePageEntryIndex(source ?: listState.firstVisibleItemIndex)
            listState.scrollToItem(0)
        } else if (previousMode != ThreadReaderMode.SCROLL_CONTINUOUS && !isSinglePageMode) {
            val page = singlePageEntries.getOrNull(singlePageModelIndex)
            val anchor = singlePageSession?.anchor
            val imageIndex = if (anchor?.blockId == null) -1 else readerEntries.indexOfFirst {
                it.post.pid.value.toLong() == anchor.postId && it.anchorBlockType == "Image" &&
                    it.anchorBlockId == anchor.blockId
            }
            if (imageIndex >= 0) {
                restoreEntryPosition(imageIndex, anchor?.blockRatio)
            } else {
                val sourceIndex = readerEntries.indexOfFirst { it.key == page?.sourceEntry?.key }.takeIf { it >= 0 }
                    ?: page?.sourceEntryIndex ?: 0
                listState.scrollToItem(sourceIndex)
            }
        }

        persistCurrentReadingState()
        previousThreadReaderMode = threadReaderMode
    }

    LaunchedEffect(state, canPersistReadingState, readerEntries) {
        if (state != ReaderState.Success || !canPersistReadingState || readerEntries.isEmpty()) {
            return@LaunchedEffect
        }
        delay(300.milliseconds)
        persistCurrentReadingState()
    }

    LaunchedEffect(isSinglePageMode, readerEntries, singlePageEntries, singlePageModelIndex) {
        if (!isSinglePageMode || state != ReaderState.Success || readerEntries.isEmpty()) return@LaunchedEffect
        if (singlePageEntries.isEmpty()) return@LaunchedEffect
        val targetIndex = singlePageModelIndex.coerceIn(0, singlePageEntries.lastIndex)
        if (targetIndex != singlePageModelIndex) {
            updateSinglePagePosition(targetIndex)
        }
        listState.scrollToItem(0)
    }

    LaunchedEffect(
        isSinglePageMode,
        hasRestoredPosition,
        imageGeometryPreflightReady,
        singlePageSession?.generation,
        singlePageModelIndex,
    ) {
        if (!isSinglePageMode) {
            hasPresentedInitialSinglePage = true
            return@LaunchedEffect
        }
        if (
            !hasRestoredPosition ||
            !imageGeometryPreflightReady ||
            hasPresentedInitialSinglePage ||
            singlePageEntries.isEmpty()
        ) {
            return@LaunchedEffect
        }
        delay(150.milliseconds)
        withFrameNanos { }
        hasPresentedInitialSinglePage = true
    }

    val targetPlanReady = !isSinglePageMode || singlePageSession?.layoutKey == singlePageLayoutKey
    LaunchedEffect(readerEntries, pendingCatalogTargetPid, targetPlanReady) {
        val pid = pendingCatalogTargetPid ?: return@LaunchedEffect
        if (!targetPlanReady) return@LaunchedEffect
        val index = entryIndexByPid[pid] ?: return@LaunchedEffect
        // Resolve against the composition that contains the newly loaded page.
        scrollToChapterTarget(index, pid)
        pendingCatalogTargetPid = null
    }

    LaunchedEffect(state, readerEntries, pendingTargetPid, targetPlanReady, singlePageEntries) {
        val pid = pendingTargetPid ?: return@LaunchedEffect
        if (state != ReaderState.Success || readerEntries.isEmpty() || !targetPlanReady) return@LaunchedEffect

        val entry = entryIndexByPid[pid]
        when {
            entry == null -> fallbackNearestPost(pid, initialPage)
            isSinglePageMode -> {
                val pageIndex = singlePageEntries.indexOfFirst { it.page.postId == pid }
                if (!updateSinglePagePosition(pageIndex)) return@LaunchedEffect
                listState.scrollToItem(0)
            }
            else -> listState.scrollToItem(entry)
        }
        hasRestoredPosition = true
        canPersistReadingState = true
        pendingTargetPid = null
    }

    val latestContentPostEndingAtIndex = rememberUpdatedState(contentPostEndingAtIndex)
    val latestUntitledLabel = rememberUpdatedState(i18n("（無標題）"))
    val readerScrollSession = remember(listState) { ReaderScrollSession() }
    fun recordCrossedIndices(indices: IntRange?) {
        indices ?: return
        for (index in indices) {
            latestContentPostEndingAtIndex.value[index]?.let { (postId, post) ->
                progressCoordinator.recordCrossedPost(
                    postId = postId,
                    title = post.title.ifBlank { latestUntitledLabel.value },
                )
            }
        }
    }

    val latestFinishScrollSession = rememberUpdatedState<suspend (Int) -> Unit> { generation ->
        val crossedIndices = readerScrollSession.finish(
            expectedGeneration = generation,
            currentIndex = listState.firstVisibleItemIndex,
        )
        if (crossedIndices != null) {
            recordCrossedIndices(crossedIndices)
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            val firstVisiblePostId = visibleItems.firstOrNull()
                ?.let { item -> readerEntries.getOrNull(item.index)?.takeIf { it.key == item.key } }
                ?.post
                ?.pid
                ?.value
                ?.toLong()
            if (firstVisiblePostId != null) {
                val passedShortPost = progressUpdateForVisiblePost(
                    postId = firstVisiblePostId,
                    visibleItems = visibleItems,
                    visibleByIndex = visibleItems.associateBy { it.index },
                    viewportTop = layoutInfo.viewportStartOffset + layoutInfo.beforeContentPadding,
                    viewportBottom = layoutInfo.viewportEndOffset - layoutInfo.afterContentPadding,
                    allowPassedShortPost = true,
                )
                if (passedShortPost?.read == true) {
                    progressCoordinator.recordCrossedPost(
                        postId = passedShortPost.targetId,
                        title = passedShortPost.title,
                    )
                }
            }
            persistCurrentReadingState()
        }
    }
    LaunchedEffect(listState) {
        launch {
            snapshotFlow { listState.firstVisibleItemIndex }
                .distinctUntilChanged()
                .collect { currentIndex ->
                    if (readerScrollSession.activeGeneration() != null) {
                        recordCrossedIndices(readerScrollSession.observe(currentIndex))
                        progressCoordinator.noteScrollStarted()
                    }
                }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, persistenceCoordinator, persistenceScope) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                persistenceScope.launch { persistCurrentReadingState(flush = true) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    // A new lifecycle owner can attach to the same composition and still needs a live writer.
    DisposableEffect(persistenceCoordinator, persistenceScope) {
        onDispose {
            val snapshot = captureLatest()
            persistenceScope.launch {
                try {
                    snapshot?.let { persistenceCoordinator.submit(it) }
                    persistenceCoordinator.flush()
                } finally {
                    persistenceScope.cancel()
                }
            }
        }
    }

    LaunchedEffect(drawerState.isOpen, state, readerEntries, canPersistReadingState) {
        if (!drawerState.isOpen || state != ReaderState.Success || !canPersistReadingState) return@LaunchedEffect
        try {
            persistCurrentReadingState(flush = true)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            Logger.e("ThreadReaderScreen", "Failed to persist reading state when drawer opened tid=${tid.value}", error)
        }
    }

    LaunchedEffect(listState, state, isSinglePageMode, scrollButtonDisplayMode, scrollButtonDirectionThreshold) {
        if (
            isSinglePageMode ||
            state != ReaderState.Success ||
            scrollButtonDisplayMode == ReaderScrollButtonDisplayMode.NEVER
        ) {
            showScrollJumpButtonAfterSlide = false
            return@LaunchedEffect
        }

        var anchorY: Long? = null
        val hideDelay = 1800.milliseconds
        var lastMotion: TimeSource.Monotonic.ValueTimeMark
        var hideJob: Job? = null
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                val currentY = index.toLong() * 1000L + offset.toLong()
                val lastY = anchorY
                if (lastY == null) {
                    anchorY = currentY
                    return@collect
                }

                val threshold = scrollButtonDirectionThreshold.coerceAtLeast(1).toLong()
                val delta = currentY - lastY
                if (delta > threshold) {
                    scrollJumpButtonPointsDown = true
                    anchorY = lastY + ((delta - threshold) / 2L) + 1L
                } else if (delta < -threshold || delta <= 0L) {
                    scrollJumpButtonPointsDown = false
                    anchorY = currentY
                }

                if (scrollButtonDisplayMode == ReaderScrollButtonDisplayMode.WHEN_USER_SLIDE) {
                    lastMotion = TimeSource.Monotonic.markNow()
                    if (hideJob?.isActive != true) {
                        showScrollJumpButtonAfterSlide = true
                        hideJob = this@LaunchedEffect.launch {
                            var remaining = hideDelay
                            do {
                                delay(remaining)
                                remaining = hideDelay - lastMotion.elapsedNow()
                            } while (remaining.isPositive())
                            showScrollJumpButtonAfterSlide = false
                        }
                    }
                }
            }
    }

    val screenVisibility = LocalScreenVisibility.current
    val singlePageImagePositions = remember(singlePageEntries, preparedBodies) {
        readerImagePositions(singlePageEntries.map { it.renderEntry }, preparedBodies)
    }
    LaunchedEffect(
        state, scrollImagePositions, singlePageImagePositions, isSinglePageMode, screenVisibility,
        readerViewportWidthPx, readerContentWidthFraction, !isSinglePageMode || imageGeometryPreflightReady,
        hasRestoredPosition,
    ) {
        if (state != ReaderState.Success || readerViewportWidthPx <= 0) return@LaunchedEffect
        if (!hasRestoredPosition) return@LaunchedEffect
        if (isSinglePageMode && !imageGeometryPreflightReady) return@LaunchedEffect
        val images = if (isSinglePageMode) singlePageImagePositions else scrollImagePositions
        if (images.isEmpty()) return@LaunchedEffect
        // Keep speculative decodes off the render path while this screen slides in.
        // An early swipe needs the current image window immediately.
        if (!isSinglePageMode && screenVisibility != null && !screenVisibility.isIdle) {
            snapshotFlow { screenVisibility.isIdle || listState.isScrollInProgress }.first { it }
        }
        val imageLoader = SingletonImageLoader.get(platformContext)
        val cookie = authRepo.cookieStore.load().orEmpty()
        val widthPx = (readerViewportWidthPx * readerContentWidthFraction).toInt().coerceAtLeast(1)
        val prefetchJobs = mutableMapOf<String, Job>()
        var visibleUrls: Set<String>
        snapshotFlow {
            if (isJumpingToEdge) {
                null
            } else if (isSinglePageMode) {
                val index = singlePageSession?.currentPageIndex ?: 0
                index..index
            } else {
                val visible = listState.layoutInfo.visibleItemsInfo
                val first = visible.firstOrNull()?.index
                val last = visible.lastOrNull()?.index
                if (first == null || last == null) null else first..last
            }
        }.map { range ->
            range?.let { nearbyReaderImages(images, it.first, it.last) }
        }.distinctUntilChanged().collect { window ->
            visibleUrls = window?.visible.orEmpty()
            // Keep overlapping requests alive, including a neighbor that just came on screen.
            for (url in prefetchJobs.keys.toList()) {
                if (window == null || url in failedImageMessages ||
                    (url !in window.visible && url !in window.adjacent)
                ) {
                    prefetchJobs.remove(url)?.cancel()
                }
            }
            if (window == null) return@collect
            // In continuous mode the visible rows already own full-size Coil requests.
            val urls = if (isSinglePageMode) window.all else window.adjacent
            debugPerfLog { "image_prefetch_window|count=${urls.size}|ahead=3|behind=2" }
            for (imageUrl in urls) {
                if (imageUrl in failedImageMessages || MissingThreadImage.isReaderUri(imageUrl)) continue
                prefetchJobs.getOrPut(imageUrl) {
                    this@LaunchedEffect.launch {
                        imagePrefetchSemaphore.withPermit {
                            // A queued request may have become visible while waiting for a permit.
                            if ((!isSinglePageMode && imageUrl in visibleUrls) || imageUrl in failedImageMessages) {
                                prefetchJobs.remove(imageUrl)
                                return@withPermit
                            }
                            debugPerfLog { "image_prefetch_start|url=${imageSourceForDiagnostics(imageUrl)}" }
                            try {
                                imageLoader.execute(
                                    buildImageRequest(
                                        context = platformContext,
                                        url = imageUrl,
                                        cookie = cookie,
                                        enableCrossfade = false,
                                    ).newBuilder()
                                        .size(Dimension.Pixels(widthPx), Dimension.Undefined)
                                        .build()
                                )
                            } finally {
                                debugPerfLog { "image_prefetch_end|cancelled=${!isActive}|url=${imageSourceForDiagnostics(imageUrl)}" }
                            }
                        }
                    }
                }
            }
        }
    }

    val canPreloadAdjacentPages = totalPages > 1 && allowAdjacentPagePreload
    LaunchedEffect(
        listState,
        state,
        posts,
        readerEntries,
        tid,
        isSinglePageMode,
        singlePageModelIndex,
        isLoadingNextPage,
        loadedPages,
        totalPages,
        canPreloadAdjacentPages,
    ) {
        if (!canPreloadAdjacentPages || state != ReaderState.Success || posts.isEmpty() || readerEntries.isEmpty()) return@LaunchedEffect

        val pagePreloadThreshold = 5

        fun handleVisibleEntryRange(range: VisibleEntryRange) {
            val firstVisibleItemIndex = range.firstIndex ?: return
            val lastVisibleItemIndex = range.lastIndex ?: return

            if (isLoadingNextPage) return

            val firstEntry = readerEntries.getOrNull(firstVisibleItemIndex)
            val firstPost = firstEntry?.post
            if (firstPost != null) {
                val page = pageByPid[firstPost.pid.value.toLong()] ?: 1
                val bounds = pageIndexBounds[page]
                if (bounds != null && firstEntry.postIndex - bounds.first <= pagePreloadThreshold) {
                    val prevPage = page - 1
                    if (prevPage >= 1 && prevPage !in loadedPages && prevPage !in failedAutoLoadPages) {
                        currentPageFetching = prevPage
                        debugPerfLog { "auto_preload_prev|page=$prevPage|first=$firstVisibleItemIndex|last=$lastVisibleItemIndex" }
                        scope.launch { loadPage(prevPage, autoTriggered = true) }
                        return
                    }
                }
            }

            val lastEntry = readerEntries.getOrNull(lastVisibleItemIndex)
            val lastPost = lastEntry?.post
            if (lastPost != null) {
                val page = pageByPid[lastPost.pid.value.toLong()] ?: 1
                val bounds = pageIndexBounds[page]
                if (bounds != null && bounds.last - lastEntry.postIndex <= pagePreloadThreshold) {
                    val nextPage = page + 1
                    if (nextPage <= totalPages && nextPage !in loadedPages && nextPage !in failedAutoLoadPages) {
                        currentPageFetching = nextPage
                        debugPerfLog { "auto_preload_next|page=$nextPage|first=$firstVisibleItemIndex|last=$lastVisibleItemIndex" }
                        scope.launch { loadPage(nextPage, autoTriggered = true) }
                        return
                    }
                }
            }
        }

        if (isSinglePageMode) {
            val currentEntry = singlePageEntries.getOrNull(singlePageModelIndex) ?: return@LaunchedEffect
            handleVisibleEntryRange(
                VisibleEntryRange(
                    firstIndex = currentEntry.sourceEntryIndex,
                    lastIndex = currentEntry.sourceEntryIndex,
                )
            )
            return@LaunchedEffect
        }

        snapshotFlow {
            val visible = listState.layoutInfo.visibleItemsInfo
            VisibleEntryRange(
                firstIndex = visible.minOfOrNull { it.index },
                lastIndex = visible.maxOfOrNull { it.index },
            )
        }
            .distinctUntilChanged()
            .collect { range -> handleVisibleEntryRange(range) }
    }

    /** The registered handler stays installed while its snapshot follows the current list projection. */
    val saveOnBack by rememberUpdatedState { saveCurrentHistoryAndPop() }
    DisposableEffect(tid, navigator) {
        val handler = {
            if (navigator.currentScreen is IThreadReaderScreen) {
                saveOnBack()
                true
            } else {
                false
            }
        }
        navigator.backHandlers.add(handler)
        onDispose {
            navigator.backHandlers.remove(handler)
        }
    }

    val nextFailedAutoLoadPage = remember(loadedPages, failedAutoLoadPages, totalPages) {
        val candidate = loadedPages.maxOrNull()?.plus(1) ?: return@remember null
        if (candidate <= totalPages && candidate in failedAutoLoadPages) candidate else null
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { size ->
                if (size.width > 0) measuredViewportWidthPx = size.width
                if (size.height > 0) readerViewportHeightPx = size.height
            }
    ) {
        if (isSinglePageMode) {
            ThreadReaderMeasureHost(
                specs = singlePageFooterMeasurementSpecs,
                poll = threadPoll,
                widthPx = readerViewportWidthPx,
                networkActions = !offlineOnly,
                linkContext = htmlLinkContext,
                onMeasured = { measurements ->
                    val changed = measurements.filter { (key, height) ->
                        singlePageMeasuredHeightCache[key] != height
                    }
                    if (changed.isNotEmpty()) {
                        singlePageMeasuredHeightCache.putAll(changed)
                        singlePageMeasuredHeightVersion += 1
                        debugPerfLog {
                            "single_page_measure_host|count=${changed.size}|${changed.entries.joinToString(",") { "${it.key}:${it.value}" }}"
                        }
                    }
                },
            )
        }

        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = drawerState.isOpen,
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = colors.creamBackground,
                    modifier = Modifier.fillMaxWidth(0.7f)
                ) {
                    // Keep the sheet's geometry, and retain its search and scroll state after first use.
                    if (!catalogRequested) return@ModalDrawerSheet
                    key(tid, authorId) {
                        ReaderCatalogPanelWithPosition(
                            listState = listState,
                            readerEntries = readerEntries,
                            pageByPid = pageByPid,
                            initialPage = initialPage,
                            singlePageCurrentPosition = currentSinglePageState?.let { state ->
                                ReaderCatalogCurrentPosition(
                                    page = state.forumPage,
                                    pid = singlePageEntries.getOrNull(singlePageModelIndex)?.sourceEntry?.post?.pid,
                                )
                            },
                            totalPages = totalPages,
                            pageSize = currentThreadPage?.pagination?.pageSize ?: 0,
                            loadedPostsByPage = catalogPostsByPage + loadedPostsByPage,
                            onLoadPage = { page ->
                                if (page in loadedPostsByPage || page in catalogPostsByPage) {
                                    true
                                } else {
                                    val downloaded = downloadRepository.getDownloadedPage(
                                        ThreadPageDownloadKey(tid.value, page, authorId?.value),
                                    )
                                    val cached = downloaded ?: threadRepository.getCachedThread(tid, authorId, page)
                                    val result = cached ?: (threadRepository.fetchThread(tid, authorId, page) as? YamiboResult.Success)?.value
                                    if (result != null) catalogPostsByPage[page] = pageLoader.displayPage(result).posts
                                    result != null
                                }
                            },
                            bookmarkedPostIds = postBookMarkEntries.values
                                .filter { it.bookmarked }
                                .mapTo(mutableSetOf()) { it.targetId },
                            readPostIds = emptySet(),
                            chapterStates = progressCoordinator.chapterStates,
                            onPageOrPostClick = { page, post ->
                                scope.launch {
                                    val activeGeneration = readerScrollSession.activeGeneration()
                                    if (activeGeneration != null) {
                                        latestFinishScrollSession.value(activeGeneration)
                                        persistenceCoordinator.flush()
                                    } else {
                                        persistCurrentReadingState(flush = true)
                                    }
                                    if (post != null) {
                                        drawerState.close()
                                        if (page !in loadedPages && !loadPage(page)) return@launch
                                        pendingCatalogTargetPid = post.pid.value.toLong()
                                    } else {
                                        // User just clicked the page header to expand catalog, load the page, don't close drawer
                                        if (page !in loadedPages) {
                                            loadPage(page)
                                        }
                                    }
                                }
                            },
                            onDownload = {
                                scope.launch {
                                    downloadSheetPage = currentVisiblePageForAction()
                                    drawerState.close()
                                    withFrameNanos { }
                                    downloadSheetOpenedAfterFavorite = false
                                    showDownloadSheet = true
                                }
                            },
                            downloadEntriesByPage = remember(threadDownloadEntries) {
                                threadDownloadEntries.associate { (key, entry) -> key.page to entry }
                            },
                            onPostLongPress = { post -> catalogActionPost = post },
                            drawerOpen = drawerState.isOpen,
                        )
                    }
                }
            }
        ) {
            val handleImageDoubleTap: (String) -> Unit = { url ->
                val cleanUrl = normalizeImageUrl(url)
                val target = posts.firstNotNullOfOrNull { post ->
                    val pageImages = preparedBodies[post.pid.value.toLong()]?.imageUrls.orEmpty()
                    val images = if (post.isFirst) {
                        pageImages + threadPoll?.options.orEmpty().mapNotNull { it.readerImageUrl() }
                    } else pageImages
                    val index = images.indexOfFirst { normalizeImageUrl(it) == cleanUrl }
                    if (index >= 0) Triple(post, images, index) else null
                }
                if (target != null) {
                    val (post, imageList, initialIndex) = target

                    navigator.navigate(
                        IImageReaderScreen(
                            tid = tid,
                            postId = post.pid,
                            fid = threadForum?.fid,
                            authorId = authorId,
                            threadTitle = title,
                            imageList = imageList,
                            initialPage = initialIndex + 1
                        )
                    )
                }
            }

            CompositionLocalProvider(
                readerPostSettingsProvider(
                    repository = novelSettingsRepository,
                    contentWidthFraction = readerContentWidthFraction,
                    textSettings = readerText,
                ),
                LocalReaderOverlayVisible provides remember { { showMenu } },
                LocalReaderImagePainterCache provides singlePageImagePainterCache,
                LocalImageClickListener provides { showMenu = !showMenu },
                LocalImageDoubleClickListener provides handleImageDoubleTap,
                LocalImageSetCoverListener provides ::applySelectedCover,
                LocalImageSetCatalogCoverListener provides if (catalogCoverKey != null) ::applySelectedCatalogCover else null,
                LocalImageSetCatalogCoverLabel provides catalogCoverLabel,
                LocalImageActionMessageListener provides { message ->
                    scope.launch {
                        feedbackController.post(message)
                    }
                },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.creamBackground)
                        .pointerInput(isSinglePageMode) {
                            if (isSinglePageMode) return@pointerInput
                            observeReaderScroll(
                                listState, readerScrollSession, scope,
                                onMoved = { dragging ->
                                    centeredEntry = null
                                    if (dragging && state == ReaderState.Success) allowAdjacentPagePreload = true
                                    preserveRestoredProgress = false
                                },
                                onScrollStarted = progressCoordinator::noteScrollStarted,
                                recordCrossedIndices = ::recordCrossedIndices,
                                finishSession = { latestFinishScrollSession.value(it) },
                            )
                        }
                        // Catalog and link jumps change the current page without a turn animation.
                        .pointerInput(
                            isSinglePageMode,
                            threadReaderMode,
                            singlePageEntries,
                            singlePageModelIndex,
                            singlePageTurnAnimating,
                        ) {
                            if (!isSinglePageMode) return@pointerInput
                            var dragDistance = 0f
                            detectDragGestures(
                                onDragStart = {
                                    if (!singlePageTurnAnimating) {
                                        dragDistance = 0f
                                        singlePageDragPreviewOffsetPx = 0f
                                    }
                                },
                                onDragCancel = {
                                    dragDistance = 0f
                                    animateSinglePageOffset(singlePageDragPreviewOffsetPx, 0f)
                                },
                                onDragEnd = {
                                    val axisSize = if (threadReaderMode == ThreadReaderMode.SINGLE_TTB) {
                                        size.height.toFloat()
                                    } else {
                                        size.width.toFloat()
                                    }
                                    singlePageDragPreviewAxisSizePx = axisSize.coerceAtLeast(1f)
                                    val threshold = axisSize * 0.25f
                                    if (axisSize > 0f && abs(dragDistance) >= threshold) {
                                        val delta = singlePageDeltaForPhysicalDrag(threadReaderMode, dragDistance)
                                        animateSinglePageMove(delta, axisSize) {
                                            scope.launch {
                                                delay(120.milliseconds)
                                                persistCurrentReadingState()
                                            }
                                        }
                                    } else {
                                        animateSinglePageOffset(singlePageDragPreviewOffsetPx, 0f)
                                    }
                                    dragDistance = 0f
                                },
                                onDrag = { change, dragAmount ->
                                    if (!singlePageTurnAnimating) {
                                        val axisSize = if (threadReaderMode == ThreadReaderMode.SINGLE_TTB) {
                                            size.height.toFloat()
                                        } else {
                                            size.width.toFloat()
                                        }.coerceAtLeast(1f)
                                        singlePageDragPreviewAxisSizePx = axisSize
                                        val axisDelta = if (threadReaderMode == ThreadReaderMode.SINGLE_TTB) {
                                            dragAmount.y
                                        } else {
                                            dragAmount.x
                                        }
                                        dragDistance += axisDelta
                                        singlePageDragPreviewOffsetPx = dragDistance.coerceIn(-axisSize, axisSize)
                                        change.consume()
                                    }
                                },
                            )
                        }
                        .pointerInput(
                            isSinglePageMode,
                            threadReaderMode,
                            touchZoneLayout,
                            reverseTouchZones,
                            singlePageEntries,
                            singlePageModelIndex,
                            singlePageTurnAnimating,
                        ) {
                            detectTapGestures { position ->
                                if (isSinglePageMode && singlePageEntries.isNotEmpty()) {
                                    if (singlePageTurnAnimating) return@detectTapGestures
                                    val action = resolveThreadReaderTapAction(
                                        layout = touchZoneLayout,
                                        xFraction = position.x / size.width.toFloat().coerceAtLeast(1f),
                                        yFraction = position.y / size.height.toFloat().coerceAtLeast(1f),
                                        reverseTouchZones = reverseTouchZones,
                                    )
                                    val delta = singlePageDeltaForTouchAction(threadReaderMode, action)
                                    if (delta == 0) {
                                        showMenu = !showMenu
                                        debugPerfLog { "toggle_overlay|showMenu=$showMenu" }
                                    } else {
                                        val axisSize = if (threadReaderMode == ThreadReaderMode.SINGLE_TTB) {
                                            size.height.toFloat()
                                        } else {
                                            size.width.toFloat()
                                        }.coerceAtLeast(1f)
                                        singlePageDragPreviewAxisSizePx = axisSize
                                        animateSinglePageMove(delta, axisSize) {
                                            scope.launch {
                                                delay(120.milliseconds)
                                                persistCurrentReadingState()
                                            }
                                        }
                                    }
                                } else {
                                    showMenu = !showMenu
                                    debugPerfLog { "toggle_overlay|showMenu=$showMenu" }
                                }
                            }
                        }
                ) {
                    when (val currentState = state) {
                        is ReaderState.Loading -> Box(
                            modifier = Modifier.systemBarsPadding().fillMaxSize()
                        ) { ThreadLoadingSkeleton() }

                        is ReaderState.Error -> Box(modifier = Modifier.systemBarsPadding().fillMaxSize()) {
                            ThreadErrorContent(
                                message = currentState.message,
                                onRetry = {
                                    state = ReaderState.Loading
                                    scope.launch {
                                        val page = currentState.retryPage
                                        if (page == null) openReader()
                                        else loadPage(page, forceRefresh = currentState.forceRefresh)
                                    }
                                }
                            )
                        }

                        is ReaderState.Success -> {
                            val topContentPadding = if (isSinglePageMode) {
                                singlePageTopReadingPadding
                            } else {
                                readerSystemTopPadding
                            }
                            val bottomContentPadding = if (isSinglePageMode) {
                                singlePageBottomReadingPadding
                            } else {
                                readerSystemBottomPadding + 40.dp
                            }
                            val singlePageMaxImageHeight = if (isSinglePageMode && readerViewportHeightPx > 0) {
                                with(density) { singlePageContentHeightPx.coerceAtLeast(1).toDp() }
                            } else {
                                null
                            }
                            val renderSinglePagePreviewEntry: @Composable (ReaderListEntry) -> Unit = { entry ->
                                val post = entry.post
                                val postId = post.pid.value.toLong()
                                when (entry.kind) {
                                    ReaderEntryKind.WholePost -> {
                                        PostRenderer(
                                            post = post,
                                            viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                            poll = threadPoll,
                                            onEdit = handleEdit,
                                            threadTitle = if (post.isFirst) threadInfo?.title ?: title else null,
                                            totalViews = threadInfo?.viewCount.takeIf { post.isFirst },
                                            totalReplies = threadInfo?.replyCount.takeIf { post.isFirst },
                                            linkContext = htmlLinkContext,
                                            cachedHeightPx = postHeightCache[postId],
                                            imageErrorMessageFor = { imageUrl ->
                                                failedImageMessages[normalizeImageUrl(imageUrl)]
                                            },
                                            imageRetryKeyFor = { imageUrl ->
                                                imageRetryKeys[normalizeImageUrl(imageUrl)] ?: 0
                                            },
                                            imageHasLoadedFor = { imageUrl ->
                                                hasPostImageLoaded(postId, imageUrl)
                                            },
                                            imageCachedHeightFor = { imageUrl ->
                                                imageHeightCache[normalizeImageUrl(imageUrl)]
                                            },
                                            imagePlaceholderAspectRatioFor = { imageUrl ->
                                                imagePlaceholderAspectRatioFor(post, imageUrl)
                                            },
                                            maxImageHeight = singlePageMaxImageHeight,
                                        )
                                    }

                                    ReaderEntryKind.SegmentedHeader -> {
                                        PostRenderer(
                                            post = post,
                                            viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                            poll = threadPoll,
                                            onEdit = handleEdit,
                                            threadTitle = if (post.isFirst) threadInfo?.title ?: title else null,
                                            totalViews = threadInfo?.viewCount.takeIf { post.isFirst },
                                            totalReplies = threadInfo?.replyCount.takeIf { post.isFirst },
                                            linkContext = htmlLinkContext,
                                            bodyBlocks = emptyList(),
                                            showFooter = false,
                                            imageErrorMessageFor = { imageUrl ->
                                                failedImageMessages[normalizeImageUrl(imageUrl)]
                                            },
                                            imageRetryKeyFor = { imageUrl ->
                                                imageRetryKeys[normalizeImageUrl(imageUrl)] ?: 0
                                            },
                                            imageHasLoadedFor = { imageUrl ->
                                                hasPostImageLoaded(postId, imageUrl)
                                            },
                                            imageCachedHeightFor = { imageUrl ->
                                                imageHeightCache[normalizeImageUrl(imageUrl)]
                                            },
                                            imagePlaceholderAspectRatioFor = { imageUrl ->
                                                imagePlaceholderAspectRatioFor(post, imageUrl)
                                            },
                                            maxImageHeight = singlePageMaxImageHeight,
                                        )
                                    }

                                    ReaderEntryKind.SegmentedBodyWithHeader,
                                    ReaderEntryKind.SegmentedBodyWithHeaderAndFooter,
                                    ReaderEntryKind.SegmentedBodyWithFooter,
                                    ReaderEntryKind.SegmentedBody -> {
                                        val showSegmentHeader =
                                            entry.kind == ReaderEntryKind.SegmentedBodyWithHeader ||
                                                entry.kind == ReaderEntryKind.SegmentedBodyWithHeaderAndFooter
                                        val showSegmentFooter =
                                            entry.kind == ReaderEntryKind.SegmentedBodyWithHeaderAndFooter ||
                                                entry.kind == ReaderEntryKind.SegmentedBodyWithFooter
                                        val segmentFooterSections = if (showSegmentFooter) {
                                            footerSectionsForAnchorBlockType(entry.anchorBlockType)
                                        } else {
                                            emptySet()
                                        }
                                        val postPage = pageByPid[postId] ?: initialPage
                                        val showTagAction = PostFooterSection.Navigation in segmentFooterSections &&
                                            post.hasSinglePageTagNavigation(
                                                postPage = postPage,
                                                isNovelThread = isNovelThread,
                                                showRegularFirstPostTagBanner = showRegularFirstPostTagBanner,
                                                showNovelFirstPostTagBanner = showNovelFirstPostTagBanner,
                                            )
                                        val showCommentReaderAction =
                                            PostFooterSection.Navigation in segmentFooterSections &&
                                                hasSinglePageCommentNavigation(isNovelThread)
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            PostRenderer(
                                                post = post,
                                                viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                                poll = threadPoll,
                                                onEdit = handleEdit,
                                                threadTitle = if (showSegmentHeader && post.isFirst) threadInfo?.title ?: title else null,
                                                totalViews = threadInfo?.viewCount.takeIf { showSegmentHeader && post.isFirst },
                                                totalReplies = threadInfo?.replyCount.takeIf { showSegmentHeader && post.isFirst },
                                                bodyBlocks = entry.bodyBlocks,
                                                linkContext = htmlLinkContext,
                                                showHeader = showSegmentHeader,
                                                showFooter = false,
                                                verticalPadding = 0.dp,
                                                imageErrorMessageFor = { imageUrl ->
                                                    failedImageMessages[normalizeImageUrl(imageUrl)]
                                                },
                                                imageRetryKeyFor = { imageUrl ->
                                                    imageRetryKeys[normalizeImageUrl(imageUrl)] ?: 0
                                                },
                                                imageHasLoadedFor = { imageUrl ->
                                                    hasPostImageLoaded(postId, imageUrl)
                                                },
                                                imageCachedHeightFor = { imageUrl ->
                                                    imageHeightCache[normalizeImageUrl(imageUrl)]
                                                },
                                                imagePlaceholderAspectRatioFor = { imageUrl ->
                                                    imagePlaceholderAspectRatioFor(post, imageUrl)
                                                },
                                                maxImageHeight = singlePageMaxImageHeight,
                                            )
                                            if (showTagAction) {
                                                CommentBanner(text = i18n("查看標籤列表"), icon = "🏷️", onClick = {})
                                            }
                                            if (showCommentReaderAction) {
                                                CommentBanner(text = i18n("點擊跳轉到評論區"), onClick = {})
                                            }
                                            if (showSegmentFooter) {
                                                PostRenderer(
                                                    post = post,
                                                    viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                                    poll = threadPoll,
                                                    bodyBlocks = emptyList(),
                                                    linkContext = htmlLinkContext,
                                                    showHeader = false,
                                                    showFooter = true,
                                                    footerSections = segmentFooterSections - PostFooterSection.Navigation,
                                                    footerRenderOptions = entry.footerRenderOptions,
                                                    verticalPadding = 0.dp,
                                                    networkActions = !offlineOnly,
                                                    onVote = handleVote,
                                                    onLoadRateOptions = {
                                                        threadRepository.fetchRatePopoutPage(
                                                            tid,
                                                            post.pid
                                                        )
                                                    },
                                                    onLoadRateResults = {
                                                        threadRepository.fetchRateResults(
                                                            tid,
                                                            post.pid
                                                        )
                                                    },
                                                    onLoadVoters = { optionId, page ->
                                                        threadRepository.fetchVoters(
                                                            tid,
                                                            optionId,
                                                            page
                                                        )
                                                    },
                                                    onRate = { score, reason, noticeAuthor ->
                                                        handleRate(
                                                            post.pid,
                                                            score,
                                                            reason,
                                                            noticeAuthor
                                                        )
                                                    },
                                                    onComment = { message -> handleComment(post.pid, message) },
                                                    onReply = { handleReply(post.pid) },
                                                )
                                            }
                                        }
                                    }

                                    ReaderEntryKind.SegmentedFooter -> {
                                        val postPage = pageByPid[postId] ?: initialPage
                                        val showTagAction = isSinglePageMode && post.hasSinglePageTagNavigation(
                                            postPage = postPage,
                                            isNovelThread = isNovelThread,
                                            showRegularFirstPostTagBanner = showRegularFirstPostTagBanner,
                                            showNovelFirstPostTagBanner = showNovelFirstPostTagBanner,
                                        )
                                        val showCommentReaderAction =
                                            isSinglePageMode && hasSinglePageCommentNavigation(isNovelThread)
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            if (showTagAction) {
                                                CommentBanner(
                                                    text = i18n("查看標籤列表"),
                                                    icon = "🏷️",
                                                    onClick = {
                                                        navigator.navigate(
                                                            ITagListScreen(
                                                                tid = tid,
                                                                initialTags = post.tags.value
                                                            )
                                                        )
                                                    }
                                                )
                                            }
                                            if (showCommentReaderAction) {
                                                CommentBanner(
                                                    text = i18n("點擊跳轉到評論區"),
                                                    onClick = {
                                                        navigator.navigate(
                                                            ICommentReaderScreen(
                                                                tid = tid,
                                                                postTitle = post.commentTitle(),
                                                                oPostId = post.pid,
                                                                authorId = authorId ?: post.author.uid
                                                            )
                                                        )
                                                    }
                                                )
                                            }
                                            PostRenderer(
                                                post = post,
                                                viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                                poll = threadPoll,
                                                bodyBlocks = emptyList(),
                                                showHeader = false,
                                                showFooter = true,
                                                footerSections = footerSectionsForAnchorBlockType(entry.anchorBlockType) - PostFooterSection.Navigation,
                                                footerRenderOptions = entry.footerRenderOptions,
                                                linkContext = htmlLinkContext,
                                                verticalPadding = 0.dp,
                                                networkActions = !offlineOnly,
                                                onVote = handleVote,
                                                onLoadRateOptions = {
                                                    threadRepository.fetchRatePopoutPage(
                                                        tid,
                                                        post.pid
                                                    )
                                                },
                                                onLoadRateResults = {
                                                    threadRepository.fetchRateResults(
                                                        tid,
                                                        post.pid
                                                    )
                                                },
                                                onLoadVoters = { optionId, page ->
                                                    threadRepository.fetchVoters(
                                                        tid,
                                                        optionId,
                                                        page
                                                    )
                                                },
                                                onRate = { score, reason, noticeAuthor ->
                                                    handleRate(
                                                        post.pid,
                                                        score,
                                                        reason,
                                                        noticeAuthor
                                                    )
                                                },
                                                onComment = { message -> handleComment(post.pid, message) },
                                                onReply = { handleReply(post.pid) },
                                            )
                                        }
                                    }

                                    ReaderEntryKind.RegularTagBanner,
                                    ReaderEntryKind.NovelTagBanner -> {
                                        CommentBanner(text = i18n("查看標籤列表"), icon = "🏷️", onClick = {})
                                    }

                                    ReaderEntryKind.NovelCommentBanner -> {
                                        CommentBanner(text = i18n("點擊跳轉到評論區"), onClick = {})
                                    }

                                    ReaderEntryKind.Separator -> {
                                        HorizontalDivider(
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                            color = colors.brownPrimary.copy(alpha = 0.15f)
                                        )
                                    }
                                }
                            }
                            val displayedReaderEntries = if (isSinglePageMode) {
                                listOfNotNull(singlePageEntries.getOrNull(singlePageModelIndex)?.renderEntry)
                            } else {
                                readerEntries
                            }
                            // The page tree changes only when the gesture crosses the preview threshold or reverses.
                            // Its exact position is consumed by the graphics layers on each frame.
                            val previewTargetDelta by remember(threadReaderMode) {
                                derivedStateOf(structuralEqualityPolicy()) {
                                    if (isSinglePageMode && abs(singlePageDragPreviewOffsetPx) > 1f) {
                                        singlePageDeltaForPhysicalDrag(threadReaderMode, singlePageDragPreviewOffsetPx)
                                    } else 0
                                }
                            }
                            val previewTargetEntry = singlePageEntries
                                .getOrNull(singlePageModelIndex + previewTargetDelta)
                                ?.takeIf { previewTargetDelta != 0 }
                                ?.renderEntry
                            Box(modifier = Modifier.fillMaxSize()) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            if (isSinglePageMode) {
                                                alpha = if (hasPresentedInitialSinglePage) 1f else 0f
                                                if (threadReaderMode == ThreadReaderMode.SINGLE_TTB) {
                                                    translationY = singlePageDragPreviewOffsetPx
                                                } else {
                                                    translationX = singlePageDragPreviewOffsetPx
                                                }
                                            }
                                        },
                                    userScrollEnabled = !isSinglePageMode,
                                    contentPadding = PaddingValues(
                                        top = topContentPadding,
                                        bottom = bottomContentPadding,
                                    )
                                ) {
                                    // A keyed end-of-page action would become the first scroll anchor
                                    // if it were measured before the background body parser returns.
                                    if (posts.isNotEmpty() && displayedReaderEntries.isEmpty()) return@LazyColumn
                                    itemsIndexed(
                                        items = displayedReaderEntries,
                                        key = { _, entry -> entry.key },
                                        contentType = { _, entry -> entry.contentType }
                                    ) { _, entry ->
                                        val post = entry.post
                                        val postId = post.pid.value.toLong()
                                        val hasTrackedImages = expectedImageUrlsByPost[postId].orEmpty().isNotEmpty()
                                        if (isSinglePageMode && committedSinglePageOverlay?.key == entry.key) {
                                            LaunchedEffect(entry.key) {
                                                // Keep the committed target over the new page until the new composition
                                                // has survived a complete frame and can take ownership of rendering.
                                                withFrameNanos { }
                                                withFrameNanos { }
                                                if (committedSinglePageOverlay?.key == entry.key) {
                                                    committedSinglePageOverlay = null
                                                }
                                            }
                                        }
                                        when (entry.kind) {
                                            ReaderEntryKind.WholePost -> {
                                                // Projection already converted this exact source. Passing its blocks
                                                // avoids rendering raw HTML and then parsing the translation again.
                                                val html = if (isSinglePageMode) null else preparedBodies[postId]
                                                    ?.takeIf { it.sourceHtml == post.contentHtml }?.displayHtml
                                                val body = if (html == null) null else {
                                                    remember(singlePagePlanningCache, postId, html) {
                                                        val key = SinglePageNormalizedBlocksKey(postId, html)
                                                        singlePagePlanningCache.normalizedBody(key) {
                                                            normalizeHtmlBlocks(HtmlParser.parseHtml(html))
                                                        }.blocks
                                                    }
                                                }
                                                PostRenderer(
                                                    post = post,
                                                    viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                                    poll = threadPoll,
                                                    bodyBlocks = body,
                                                    showFooter = !entry.separateHeavyFooter,
                                                    bottomPadding = if (entry.separateHeavyFooter) 0.dp else 8.dp,
                                                    modifier = Modifier.onSizeChanged { size ->
                                                        progressCoordinator.updateItemHeight(entry.key, size.height)
                                                    },
                                                    onEdit = handleEdit,
                                                    threadTitle = if (post.isFirst) threadInfo?.title ?: title else null,
                                                    totalViews = threadInfo?.viewCount.takeIf { post.isFirst },
                                                    totalReplies = threadInfo?.replyCount.takeIf { post.isFirst },
                                                    linkContext = htmlLinkContext,
                                                    networkActions = !offlineOnly,
                                                    onVote = handleVote,
                                                    onLoadRateOptions = {
                                                        threadRepository.fetchRatePopoutPage(
                                                            tid,
                                                            post.pid
                                                        )
                                                    },
                                                    onLoadRateResults = {
                                                        threadRepository.fetchRateResults(
                                                            tid,
                                                            post.pid
                                                        )
                                                    },
                                                    onLoadVoters = { optionId, page ->
                                                        threadRepository.fetchVoters(
                                                            tid,
                                                            optionId,
                                                            page
                                                        )
                                                    },
                                                    onRate = { score, reason, noticeAuthor ->
                                                        handleRate(
                                                            post.pid,
                                                            score,
                                                            reason,
                                                            noticeAuthor
                                                        )
                                                    },
                                                    onComment = { message -> handleComment(post.pid, message) },
                                                    onReply = { handleReply(post.pid) },
                                                    cachedHeightPx = if (hasTrackedImages) postHeightCache[postId] else null,
                                                    onHeightChanged = if (hasTrackedImages) {
                                                        { heightPx -> handlePostHeightChanged(post, heightPx) }
                                                    } else {
                                                        null
                                                    },
                                                    onImageSuccess = { imageUrl ->
                                                        handlePostImageSuccess(
                                                            post,
                                                            imageUrl
                                                        )
                                                    },
                                                    onImageError = { imageUrl, message ->
                                                        handlePostImageError(
                                                            imageUrl,
                                                            message
                                                        )
                                                    },
                                                    onImageReload = { imageUrl -> handlePostImageReload(imageUrl) },
                                                    imageErrorMessageFor = { imageUrl ->
                                                        failedImageMessages[normalizeImageUrl(imageUrl)]
                                                    },
                                                    imageRetryKeyFor = { imageUrl ->
                                                        imageRetryKeys[normalizeImageUrl(imageUrl)] ?: 0
                                                    },
                                                    imageHasLoadedFor = { imageUrl ->
                                                        hasPostImageLoaded(postId, imageUrl)
                                                    },
                                                    imageCachedHeightFor = { imageUrl ->
                                                        imageHeightCache[normalizeImageUrl(imageUrl)]
                                                    },
                                                    imagePlaceholderAspectRatioFor = { imageUrl ->
                                                        imagePlaceholderAspectRatioFor(post, imageUrl)
                                                    },
                                                    maxImageHeight = singlePageMaxImageHeight,
                                                    onImageHeightChanged = { imageUrl, heightPx ->
                                                        handleImageHeightChanged(imageUrl, heightPx)
                                                    },
                                                    onImageAspectRatioChanged = { imageUrl, aspectRatio ->
                                                        handleImageAspectRatioChanged(imageUrl, aspectRatio)
                                                    },
                                                )
                                            }

                                            ReaderEntryKind.SegmentedHeader -> {
                                                PostRenderer(
                                                    post = post,
                                                    viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                                    poll = threadPoll,
                                                    modifier = Modifier.onSizeChanged { size ->
                                                        progressCoordinator.updateItemHeight(entry.key, size.height)
                                                    },
                                                    onEdit = handleEdit,
                                                    threadTitle = if (post.isFirst) threadInfo?.title ?: title else null,
                                                    totalViews = threadInfo?.viewCount.takeIf { post.isFirst },
                                                    totalReplies = threadInfo?.replyCount.takeIf { post.isFirst },
                                                    linkContext = htmlLinkContext,
                                                    bodyBlocks = emptyList(),
                                                    showFooter = false,
                                                    onImageSuccess = { imageUrl ->
                                                        handlePostImageSuccess(
                                                            post,
                                                            imageUrl
                                                        )
                                                    },
                                                    onImageError = { imageUrl, message ->
                                                        handlePostImageError(
                                                            imageUrl,
                                                            message
                                                        )
                                                    },
                                                    onImageReload = { imageUrl -> handlePostImageReload(imageUrl) },
                                                    imageErrorMessageFor = { imageUrl ->
                                                        failedImageMessages[normalizeImageUrl(imageUrl)]
                                                    },
                                                    imageRetryKeyFor = { imageUrl ->
                                                        imageRetryKeys[normalizeImageUrl(imageUrl)] ?: 0
                                                    },
                                                    imageHasLoadedFor = { imageUrl ->
                                                        hasPostImageLoaded(postId, imageUrl)
                                                    },
                                                    imageCachedHeightFor = { imageUrl ->
                                                        imageHeightCache[normalizeImageUrl(imageUrl)]
                                                    },
                                                    imagePlaceholderAspectRatioFor = { imageUrl ->
                                                        imagePlaceholderAspectRatioFor(post, imageUrl)
                                                    },
                                                    maxImageHeight = singlePageMaxImageHeight,
                                                    onImageHeightChanged = { imageUrl, heightPx ->
                                                        handleImageHeightChanged(imageUrl, heightPx)
                                                    },
                                                    onImageAspectRatioChanged = { imageUrl, aspectRatio ->
                                                        handleImageAspectRatioChanged(imageUrl, aspectRatio)
                                                    },
                                                )
                                            }

                                            ReaderEntryKind.SegmentedBodyWithHeader,
                                            ReaderEntryKind.SegmentedBodyWithHeaderAndFooter,
                                            ReaderEntryKind.SegmentedBodyWithFooter,
                                            ReaderEntryKind.SegmentedBody -> {
                                                val showSegmentHeader =
                                                    entry.kind == ReaderEntryKind.SegmentedBodyWithHeader ||
                                                        entry.kind == ReaderEntryKind.SegmentedBodyWithHeaderAndFooter
                                                val showSegmentFooter =
                                                    entry.kind == ReaderEntryKind.SegmentedBodyWithHeaderAndFooter ||
                                                        entry.kind == ReaderEntryKind.SegmentedBodyWithFooter
                                                val segmentFooterSections = if (showSegmentFooter) {
                                                    footerSectionsForAnchorBlockType(entry.anchorBlockType)
                                                } else {
                                                    emptySet()
                                                }
                                                val postPage = pageByPid[postId] ?: initialPage
                                                val showTagAction =
                                                    PostFooterSection.Navigation in segmentFooterSections &&
                                                        post.hasSinglePageTagNavigation(
                                                            postPage = postPage,
                                                            isNovelThread = isNovelThread,
                                                            showRegularFirstPostTagBanner = showRegularFirstPostTagBanner,
                                                            showNovelFirstPostTagBanner = showNovelFirstPostTagBanner,
                                                        )
                                                val showCommentReaderAction =
                                                    PostFooterSection.Navigation in segmentFooterSections &&
                                                        hasSinglePageCommentNavigation(isNovelThread)
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .onSizeChanged { size ->
                                                            progressCoordinator.updateItemHeight(entry.key, size.height)
                                                        }
                                                ) {
                                                    PostRenderer(
                                                        post = post,
                                                        viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                                        poll = threadPoll,
                                                        onEdit = handleEdit,
                                                        threadTitle = if (showSegmentHeader && post.isFirst) threadInfo?.title ?: title else null,
                                                        totalViews = threadInfo?.viewCount.takeIf { showSegmentHeader && post.isFirst },
                                                        totalReplies = threadInfo?.replyCount.takeIf { showSegmentHeader && post.isFirst },
                                                        bodyBlocks = entry.bodyBlocks,
                                                        linkContext = htmlLinkContext,
                                                        showHeader = showSegmentHeader,
                                                        showFooter = false,
                                                        verticalPadding = 0.dp,
                                                        onImageSuccess = { imageUrl ->
                                                            handlePostImageSuccess(
                                                                post,
                                                                imageUrl
                                                            )
                                                        },
                                                        onImageError = { imageUrl, message ->
                                                            handlePostImageError(
                                                                imageUrl,
                                                                message
                                                            )
                                                        },
                                                        onImageReload = { imageUrl -> handlePostImageReload(imageUrl) },
                                                        imageErrorMessageFor = { imageUrl ->
                                                            failedImageMessages[normalizeImageUrl(imageUrl)]
                                                        },
                                                        imageRetryKeyFor = { imageUrl ->
                                                            imageRetryKeys[normalizeImageUrl(imageUrl)] ?: 0
                                                        },
                                                        imageHasLoadedFor = { imageUrl ->
                                                            hasPostImageLoaded(postId, imageUrl)
                                                        },
                                                        imageCachedHeightFor = { imageUrl ->
                                                            imageHeightCache[normalizeImageUrl(imageUrl)]
                                                        },
                                                        imagePlaceholderAspectRatioFor = { imageUrl ->
                                                            imagePlaceholderAspectRatioFor(post, imageUrl)
                                                        },
                                                        maxImageHeight = singlePageMaxImageHeight,
                                                        onImageHeightChanged = { imageUrl, heightPx ->
                                                            handleImageHeightChanged(imageUrl, heightPx)
                                                        },
                                                        onImageAspectRatioChanged = { imageUrl, aspectRatio ->
                                                            handleImageAspectRatioChanged(imageUrl, aspectRatio)
                                                        },
                                                    )
                                                    if (showTagAction) {
                                                        CommentBanner(
                                                            text = i18n("查看標籤列表"),
                                                            icon = "🏷️",
                                                            onClick = {
                                                                navigator.navigate(
                                                                    ITagListScreen(
                                                                        tid = tid,
                                                                        initialTags = post.tags.value
                                                                    )
                                                                )
                                                            }
                                                        )
                                                    }
                                                    if (showCommentReaderAction) {
                                                        CommentBanner(
                                                            text = i18n("點擊跳轉到評論區"),
                                                            onClick = {
                                                                navigator.navigate(
                                                                    ICommentReaderScreen(
                                                                        tid = tid,
                                                                        postTitle = post.commentTitle(),
                                                                        oPostId = post.pid,
                                                                        authorId = authorId ?: post.author.uid
                                                                    )
                                                                )
                                                            }
                                                        )
                                                    }
                                                    if (showSegmentFooter) {
                                                        PostRenderer(
                                                            post = post,
                                                            viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                                            poll = threadPoll,
                                                            bodyBlocks = emptyList(),
                                                            showHeader = false,
                                                            showFooter = true,
                                                            footerSections = segmentFooterSections - PostFooterSection.Navigation,
                                                            footerRenderOptions = entry.footerRenderOptions,
                                                            linkContext = htmlLinkContext,
                                                            verticalPadding = 0.dp,
                                                            networkActions = !offlineOnly,
                                                            onVote = handleVote,
                                                            onLoadRateOptions = {
                                                                threadRepository.fetchRatePopoutPage(
                                                                    tid,
                                                                    post.pid
                                                                )
                                                            },
                                                            onLoadRateResults = {
                                                                threadRepository.fetchRateResults(
                                                                    tid,
                                                                    post.pid
                                                                )
                                                            },
                                                            onLoadVoters = { optionId, page ->
                                                                threadRepository.fetchVoters(
                                                                    tid,
                                                                    optionId,
                                                                    page
                                                                )
                                                            },
                                                            onRate = { score, reason, noticeAuthor ->
                                                                handleRate(
                                                                    post.pid,
                                                                    score,
                                                                    reason,
                                                                    noticeAuthor
                                                                )
                                                            },
                                                            onComment = { message -> handleComment(post.pid, message) },
                                                            onReply = { handleReply(post.pid) },
                                                        )
                                                    }
                                                }
                                            }

                                            ReaderEntryKind.SegmentedFooter -> {
                                                val postPage = pageByPid[postId] ?: initialPage
                                                val showTagAction = isSinglePageMode && post.hasSinglePageTagNavigation(
                                                    postPage = postPage,
                                                    isNovelThread = isNovelThread,
                                                    showRegularFirstPostTagBanner = showRegularFirstPostTagBanner,
                                                    showNovelFirstPostTagBanner = showNovelFirstPostTagBanner,
                                                )
                                                val showCommentReaderAction =
                                                    isSinglePageMode && hasSinglePageCommentNavigation(isNovelThread)
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .onSizeChanged { size ->
                                                            progressCoordinator.updateItemHeight(entry.key, size.height)
                                                        }
                                                ) {
                                                    if (showTagAction) {
                                                        CommentBanner(
                                                            text = i18n("查看標籤列表"),
                                                            icon = "🏷️",
                                                            onClick = {
                                                                navigator.navigate(
                                                                    ITagListScreen(
                                                                        tid = tid,
                                                                        initialTags = post.tags.value
                                                                    )
                                                                )
                                                            }
                                                        )
                                                    }
                                                    if (showCommentReaderAction) {
                                                        CommentBanner(
                                                            text = i18n("點擊跳轉到評論區"),
                                                            onClick = {
                                                                navigator.navigate(
                                                                    ICommentReaderScreen(
                                                                        tid = tid,
                                                                        postTitle = post.commentTitle(),
                                                                        oPostId = post.pid,
                                                                        authorId = authorId ?: post.author.uid
                                                                    )
                                                                )
                                                            }
                                                        )
                                                    }
                                                    PostRenderer(
                                                        post = post,
                                                        viewer = currentThreadPage?.viewer.takeUnless { offlineOnly },
                                                        poll = threadPoll,
                                                        bodyBlocks = emptyList(),
                                                        showHeader = false,
                                                        showFooter = true,
                                                        footerSections = footerSectionsForAnchorBlockType(entry.anchorBlockType) - PostFooterSection.Navigation,
                                                        footerRenderOptions = entry.footerRenderOptions,
                                                        linkContext = htmlLinkContext,
                                                        verticalPadding = 0.dp,
                                                        bottomPadding = if (entry.separateHeavyFooter) 8.dp else 0.dp,
                                                        networkActions = !offlineOnly,
                                                        onVote = handleVote,
                                                        onLoadRateOptions = {
                                                            threadRepository.fetchRatePopoutPage(
                                                                tid,
                                                                post.pid
                                                            )
                                                        },
                                                        onLoadRateResults = {
                                                            threadRepository.fetchRateResults(
                                                                tid,
                                                                post.pid
                                                            )
                                                        },
                                                        onLoadVoters = { optionId, page ->
                                                            threadRepository.fetchVoters(
                                                                tid,
                                                                optionId,
                                                                page
                                                            )
                                                        },
                                                        onRate = { score, reason, noticeAuthor ->
                                                            handleRate(
                                                                post.pid,
                                                                score,
                                                                reason,
                                                                noticeAuthor
                                                            )
                                                        },
                                                        onComment = { message -> handleComment(post.pid, message) },
                                                        onReply = { handleReply(post.pid) },
                                                    )
                                                }
                                            }

                                            ReaderEntryKind.RegularTagBanner,
                                            ReaderEntryKind.NovelTagBanner -> {
                                                CommentBanner(
                                                    text = i18n("查看標籤列表"),
                                                    icon = "🏷️",
                                                    onClick = {
                                                        navigator.navigate(
                                                            ITagListScreen(
                                                                tid = tid,
                                                                initialTags = post.tags.value
                                                            )
                                                        )
                                                    }
                                                )
                                            }

                                            ReaderEntryKind.NovelCommentBanner -> {
                                                CommentBanner(
                                                    text = i18n("點擊跳轉到評論區"),
                                                    onClick = {
                                                        navigator.navigate(
                                                            ICommentReaderScreen(
                                                                tid = tid,
                                                                postTitle = post.commentTitle(),
                                                                oPostId = post.pid,
                                                                authorId = authorId ?: post.author.uid
                                                            )
                                                        )
                                                    }
                                                )
                                            }

                                            ReaderEntryKind.Separator -> {
                                                HorizontalDivider(
                                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                                    color = colors.brownPrimary.copy(alpha = 0.15f)
                                                )
                                            }
                                        }
                                    }

                                    if (isLoadingNextPage) {
                                        item {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 16.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(
                                                    color = colors.brownPrimary,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            }
                                        }
                                    }

                                    if (nextFailedAutoLoadPage != null) {
                                        item(key = "retry_page_$nextFailedAutoLoadPage") {
                                            CommentBanner(
                                                text = i18n("第 {} 頁載入失敗，點擊重試", nextFailedAutoLoadPage),
                                                icon = "↻",
                                                onClick = {
                                                    scope.launch {
                                                        failedAutoLoadPages.remove(nextFailedAutoLoadPage)
                                                        loadPage(nextFailedAutoLoadPage)
                                                    }
                                                }
                                            )
                                        }
                                    }

                                    if (
                                        totalPages in loadedPages &&
                                        posts.isNotEmpty() &&
                                        (!isSinglePageMode || isMeaningfulLastLoadedBoundaryForUpdateWarning(
                                            currentVisiblePageForAction()
                                        ))
                                    ) {
                                        item(key = "refresh_last_page_$totalPages") {
                                            CommentBanner(
                                                text = i18n("重新整理最後一頁"),
                                                icon = "↻",
                                                onClick = {
                                                    scope.launch {
                                                        val key = ThreadPageDownloadKey(
                                                            tid.value,
                                                            totalPages,
                                                            authorId?.value
                                                        )
                                                        if (downloadRepository.getStatus(key) in setOf(
                                                                DownloadStatus.Downloaded,
                                                                DownloadStatus.UpdateAvailable,
                                                            )
                                                        ) {
                                                            showRefreshDownloadedDialog = true
                                                        } else {
                                                            state = ReaderState.Loading
                                                            loadPage(totalPages, forceRefresh = true)
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                        item {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 32.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    text = i18n("- 沒有更多內容了 -"),
                                                    color = colors.textDark.copy(alpha = 0.5f),
                                                    fontSize = 12.sp
                                                )
                                            }
                                        }
                                    }
                                }
                                val transitionOverlayEntry = previewTargetEntry ?: committedSinglePageOverlay
                                if (transitionOverlayEntry != null) {
                                    val isDragPreview = previewTargetEntry != null
                                    val previewFromEnd = physicalDragForSinglePageDelta(threadReaderMode, previewTargetDelta) < 0f
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .zIndex(if (isDragPreview) 1f else 2f)
                                            .graphicsLayer {
                                                val offset = if (isDragPreview) {
                                                    val axisSize = singlePageDragPreviewAxisSizePx
                                                    (if (previewFromEnd) axisSize else -axisSize) + singlePageDragPreviewOffsetPx
                                                } else {
                                                    0f
                                                }
                                                if (threadReaderMode == ThreadReaderMode.SINGLE_TTB) {
                                                    translationY = offset
                                                } else {
                                                    translationX = offset
                                                }
                                            }
                                    ) {
                                        LazyColumn(
                                            modifier = Modifier.fillMaxSize(),
                                            userScrollEnabled = false,
                                            contentPadding = PaddingValues(
                                                top = topContentPadding,
                                                bottom = bottomContentPadding,
                                            )
                                        ) {
                                            item(
                                                key = transitionOverlayEntry.key,
                                                contentType = transitionOverlayEntry.contentType,
                                            ) {
                                                renderSinglePagePreviewEntry(transitionOverlayEntry)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (keepSystemBarsBackground) {
                        Spacer(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .windowInsetsTopHeight(WindowInsets.statusBars)
                                .drawBehind { drawRect(if (readerUsesBrownSystemBar()) colors.brownDeep else colors.creamBackground) }
                        )
                        Spacer(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .windowInsetsBottomHeight(WindowInsets.navigationBars)
                                .background(colors.creamBackground)
                        )
                    }

                    val progressHintBottomPadding = if (keepSystemBarsBackground) {
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    } else {
                        0.dp
                    }
                    ThreadReaderProgressOverlay(
                        visible = !isSinglePageMode && !showSettingsPanel && state == ReaderState.Success,
                        showHint = showPageProgressHint,
                        listState = listState,
                        readerEntries = readerEntries,
                        pageByPid = pageByPid,
                        totalPages = totalPages,
                        initialPage = initialPage,
                        onSeek = { fraction -> seekReader(fraction) },
                        slideBarModifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(
                                bottom = 48.dp,
                                end = 0.dp,
                            ),
                        hintModifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 0.dp, bottom = progressHintBottomPadding),
                    )
                    val singlePageHintProgress = currentSinglePageState
                        ?.takeIf { it.currentPostPageCount > 1 }
                        ?.let { pageState ->
                            val total = pageState.currentPostPageCount.coerceAtLeast(1)
                            val page = (pageState.currentPostPageIndex + 1).coerceIn(1, total)
                            ReaderPageProgress(
                                page = page,
                                totalPages = total,
                                fraction = page.toFloat() / total.toFloat(),
                            )
                        }
                    ReaderPageProgressHint(
                        progress = { singlePageHintProgress },
                        visible = isSinglePageMode &&
                            !showMenu &&
                            !showSettingsPanel &&
                            state == ReaderState.Success &&
                            showPageProgressHint,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 0.dp, bottom = progressHintBottomPadding),
                    )

                    val canShowJumpButton = state == ReaderState.Success && readerEntries.isNotEmpty() &&
                        scrollButtonDisplayMode != ReaderScrollButtonDisplayMode.NEVER
                    val scrollJumpBottomPadding = if (keepSystemBarsBackground) {
                        WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 96.dp
                    } else {
                        96.dp
                    }
                    if (!isSinglePageMode && !showSettingsPanel) {
                        ReaderScrollJumpButton(
                            visible = {
                                canShowJumpButton && (scrollButtonDisplayMode == ReaderScrollButtonDisplayMode.ALWAYS ||
                                    showScrollJumpButtonAfterSlide)
                            },
                            pointsDown = { scrollJumpButtonPointsDown },
                            onClick = {
                                scope.launch {
                                    val targetIndex = scrollJumpTargetIndex()
                                    if (targetIndex != null) {
                                        allowAdjacentPagePreload = true
                                        isJumpingToEdge = true
                                        try {
                                            listState.animateScrollToItem(targetIndex)
                                        } finally {
                                            isJumpingToEdge = false
                                        }
                                    } else {
                                        feedbackController.post(i18n("目前無法定位跳轉位置"))
                                    }
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = scrollJumpBottomPadding),
                        )
                    }

                    // Overlay menu
                    ReaderOverlayMenu(
                        onReaderMode = { showReadingMode = true },
                        visible = showMenu,
                        title = threadInfo?.title ?: title,
                        isFavorited = isFavorited,
                        onBack = { saveCurrentHistoryAndPop() },
                        onCatalog = {
                            catalogRequested = true
                            scope.launch {
                                // Queue the tap-time position. The open drawer flushes it after the transition.
                                persistCurrentReadingState()
                                drawerState.open()
                            }
                        },
                        onFavorite = { launchFavoriteTask("toggle") { favoriteActions.toggle(favoriteTarget()) } },
                        onFavoriteLongPress = {
                            scope.launch {
                                val target = favoriteTarget()
                                favoriteDialogCategories = favoriteRepository.getCategories()
                                favoriteDialogOptions = favoriteRepository.getCollectionOptions()
                                val selection = favoriteRepository.getFavoriteLocationSelection(target)
                                favoriteDialogCategorySelection = selection.categoryIds
                                favoriteDialogSelection = selection.collectionIds
                                showFavoriteDialog = true
                            }
                        },
                        onShare = {
                            val url = normalizeYamiboUrl("forum.php?mod=viewthread&tid=${tid.value}&mobile=2")
                            shareText(platformContext, url, title)
                        },
                        onReply = if (currentThreadPage?.permissions?.canReplyThread == true && !offlineOnly) ({ handleReply(null) }) else null,
                        // Reload the current page
                        onRefresh = {
                            scope.launch {
                                val page = currentVisiblePageForAction()
                                val key = ThreadPageDownloadKey(tid.value, page, authorId?.value)
                                if (downloadRepository.getStatus(key) in setOf(
                                        DownloadStatus.Downloaded,
                                        DownloadStatus.UpdateAvailable,
                                    )
                                ) {
                                    showRefreshDownloadedDialog = true
                                } else {
                                    state = ReaderState.Loading
                                    loadPage(page, forceRefresh = true)
                                }
                            }
                        },
                        onSettings = {
                            showSettingsPanel = true
                            showMenu = false
                        },
                        singlePageProgress = currentSinglePageState
                            ?.takeIf { isSinglePageMode && it.currentPostPageCount > 1 }
                            ?.let { pageState ->
                                ReaderSinglePageProgress(
                                    currentPage = pageState.currentPostPageIndex,
                                    totalPages = pageState.currentPostPageCount,
                                    rtl = threadReaderMode == ThreadReaderMode.SINGLE_RTL,
                                )
                            },
                        onSinglePageProgressChange = { pageIndex ->
                            currentSinglePageState?.let { pageState ->
                                val target = singlePageProgressByPageIndex.indexForPostPage(pageState, pageIndex)
                                if (target != null && target != singlePageModelIndex) {
                                    updateSinglePagePosition(target)
                                }
                            }
                        },
                        onSinglePageProgressCommit = {
                            scope.launch { persistCurrentReadingState() }
                        },
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )

                    // Navigation Bar blocking scrim if settings are open
                    if (showSettingsPanel) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { showSettingsPanel = false }
                        )
                    }

                    val appSettingsRepo = LocalAppSettingsRepository.current

                    NovelReaderSettingsPanel(
                        visible = showSettingsPanel,
                        appSettingsRepo = appSettingsRepo,
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }
        if (catalogVisible) {
            Spacer(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .background(colors.brownDeep)
                    .zIndex(2f)
            )
        }

        if (showReadingMode) {
            val mode = if (isNovelThread) ForumReadingMode.Novel else ForumReadingMode.Forum
            ReaderModeDialog(i18n("閱讀模式"), mode, { showReadingMode = false }) { target ->
                showReadingMode = false
                if (target != mode) scope.launch {
                    val info = threadInfo ?: return@launch
                    val author = authorId ?: info.author.uid.takeIf { it.value > 0 && info.author.anonymous != true }
                    if (author == null && target != ForumReadingMode.Forum) {
                        feedbackController.post(i18n("目前無法定位跳轉位置"))
                        return@launch
                    }
                    persistCurrentReadingState(flush = true)
                    val destination = if (target == ForumReadingMode.SmartComic) {
                        val seed = ComicChapter(tid, info.title, null, 0, 1)
                        IImageReaderScreen(tid, null, info.fid, info.title, smartSeed = seed, authorId = author,
                            loadHistory = true, offlineOnly = offlineOnly, offlinePage = offlinePage, fromModeSwitch = true)
                    } else {
                        val novel = target == ForumReadingMode.Novel
                        IThreadReaderScreen(tid, info.title, threadType = if (novel) ReadHistoryRepository.ThreadEntryType.Novel
                            else ReadHistoryRepository.ThreadEntryType.Normal, authorId = if (novel) author else null,
                            offlineOnly = offlineOnly, offlinePage = offlinePage, initialPage = offlinePage?.page ?: 1, fromModeSwitch = true)
                    }
                    showMenu = false
                    navigator.navigate(destination)
                }
            }
        }

        if (showDownloadSheet) {
            val pageStatus = threadDownloadEntries
                .firstOrNull { it.first.page == downloadSheetPage }
                ?.second
                ?.status
                ?: DownloadStatus.NotDownloaded
            val completedOrActiveStatuses = setOf(
                DownloadStatus.Queued,
                DownloadStatus.Downloading,
                DownloadStatus.Downloaded,
                DownloadStatus.Paused,
                DownloadStatus.UpdateAvailable,
            )
            val completedOrActivePages = threadDownloadEntries
                .filter { it.second.status in completedOrActiveStatuses }
                .mapTo(mutableSetOf()) { it.first.page }
            ReaderDownloadSheet(
                onDismiss = {
                    showDownloadSheet = false
                    downloadSheetOpenedAfterFavorite = false
                },
                showDownloadPage = pageStatus == DownloadStatus.NotDownloaded ||
                    pageStatus == DownloadStatus.Failed,
                showDownloadThread = (1..totalPages).any { it !in completedOrActivePages },
                showDownloadThreadExceptLastPage = totalPages > 1 &&
                    (1 until totalPages).any { it !in completedOrActivePages },
                showClearPage = pageStatus != DownloadStatus.NotDownloaded,
                showClearThread = threadDownloadEntries.isNotEmpty(),
                onDownloadPage = {
                    val page = downloadSheetPage
                    showDownloadSheet = false
                    downloadSheetOpenedAfterFavorite = false
                    launchDownloadTask("page:$page") {
                        downloadRepository.enqueuePage(tid, threadInfo?.title ?: title, authorId, page)
                            .onSuccess { feedbackController.post(i18n("已加入下載佇列")) }
                            .onFailure { error ->
                                Logger.e(
                                    "ThreadReaderScreen",
                                    "Failed to enqueue page download tid=${tid.value} page=$page",
                                    error
                                )
                                feedbackController.post(error.message ?: i18n("下載失敗"))
                                if (!downloadRepository.isStorageReady()) {
                                    navigator.navigate(ISettingsCategoryScreen("storage"))
                                }
                            }
                    }
                },
                onDownloadThread = {
                    showDownloadSheet = false
                    downloadSheetOpenedAfterFavorite = false
                    launchDownloadTask("all") {
                        downloadRepository.enqueueThread(tid, threadInfo?.title ?: title, authorId)
                            .onSuccess { feedbackController.post(i18n("已加入完整 Thread 下載")) }
                            .onFailure { error ->
                                Logger.e(
                                    "ThreadReaderScreen",
                                    "Failed to enqueue thread download tid=${tid.value}",
                                    error
                                )
                                feedbackController.post(error.message ?: i18n("下載失敗"))
                                if (!downloadRepository.isStorageReady()) {
                                    navigator.navigate(ISettingsCategoryScreen("storage"))
                                }
                            }
                    }
                },
                onDownloadThreadExceptLastPage = {
                    showDownloadSheet = false
                    downloadSheetOpenedAfterFavorite = false
                    launchDownloadTask("except-last") {
                        downloadRepository.enqueueThreadExceptLastPage(
                            tid,
                            threadInfo?.title ?: title,
                            authorId,
                        )
                            .onSuccess { feedbackController.post(i18n("已加入除最後一頁外的下載")) }
                            .onFailure { error ->
                                Logger.e(
                                    "ThreadReaderScreen",
                                    "Failed to enqueue thread download except last page tid=${tid.value}",
                                    error
                                )
                                feedbackController.post(error.message ?: i18n("下載失敗"))
                                if (!downloadRepository.isStorageReady()) {
                                    navigator.navigate(ISettingsCategoryScreen("storage"))
                                }
                            }
                    }
                },
                onClearPage = {
                    val page = downloadSheetPage
                    showDownloadSheet = false
                    downloadSheetOpenedAfterFavorite = false
                    launchDownloadTask("clear-page:$page") {
                        downloadRepository.clearPage(ThreadPageDownloadKey(tid.value, page, authorId?.value))
                        feedbackController.post(i18n("已清除目前頁下載"))
                    }
                },
                onClearThread = {
                    val page = currentVisiblePageForAction()
                    showDownloadSheet = false
                    downloadSheetOpenedAfterFavorite = false
                    launchDownloadTask("clear-thread") {
                        downloadRepository.clearThread(ThreadPageDownloadKey(tid.value, page, authorId?.value))
                        feedbackController.post(i18n("已清除整個 Thread 下載"))
                    }
                },
                doNotAskAgain = if (downloadSheetOpenedAfterFavorite) {
                    !favoriteAddDownloadPromptEnabled
                } else {
                    null
                },
                onDoNotAskAgainChange = if (downloadSheetOpenedAfterFavorite) {
                    { checked -> appSettingsRepository.favoriteAddDownloadPromptEnabled.setValue(!checked) }
                } else {
                    null
                },
            )
        }

        if (showDownloadedLastPageWarning) {
            Card(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 132.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = colors.creamSurface),
                elevation = CardDefaults.cardElevation(4.dp),
                onClick = { showRefreshDownloadedDialog = true },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(i18n("此頁可能有新回覆"), color = colors.textStrong, fontSize = 15.sp)
                        Text(
                            i18n("建議從網站刷新此下載頁"),
                            color = colors.textDark.copy(alpha = 0.68f),
                            fontSize = 12.sp
                        )
                    }
                    Text(i18n("刷新"), color = colors.brownPrimary, fontSize = 14.sp)
                    TextButton(
                        onClick = {
                            val page = currentVisiblePageForAction()
                            dismissedUpdateWarningPages = dismissedUpdateWarningPages + page
                            showDownloadedLastPageWarning = false
                        },
                    ) {
                        Text("×", color = colors.textDark, fontSize = 20.sp)
                    }
                }
            }
        }

        if (
            isSinglePageMode &&
            state == ReaderState.Success &&
            (!hasPresentedInitialSinglePage || singlePageEntries.isEmpty())
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.creamBackground)
                    .systemBarsPadding()
                    .zIndex(3f)
            ) {
                ThreadLoadingSkeleton()
            }
        }

    }

    if (showRefreshDownloadedDialog) {
        AlertDialog(
            onDismissRequest = { showRefreshDownloadedDialog = false },
            title = { Text(i18n("刷新已下載頁面"), color = colors.textStrong) },
            text = {
                Text(
                    i18n("將從網站重新抓取目前頁，成功後覆蓋舊的下載內容。失敗時會保留原下載。"),
                    color = colors.textDark
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val page = currentVisiblePageForAction()
                        showRefreshDownloadedDialog = false
                        scope.launch {
                            state = ReaderState.Loading
                            when (val result =
                                downloadRepository.refreshPage(tid, threadInfo?.title ?: title, authorId, page)) {
                                is YamiboResult.Success -> {
                                    loadedPageSnapshots = loadedPageSnapshots - page
                                    loadPage(page)
                                    feedbackController.post(i18n("已刷新下載內容"))
                                }

                                else -> {
                                    state = ReaderState.Success
                                    feedbackController.post(i18n("刷新失敗: {}", i18n(errorMessages.resolve(result))))
                                }
                            }
                        }
                    }
                ) {
                    Text(i18n("刷新"), color = colors.brownPrimary)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRefreshDownloadedDialog = false }) {
                    Text(i18n("取消"), color = colors.textDark)
                }
            },
            containerColor = colors.creamSurface,
        )
    }

    if (showFavoriteDialog) {
        val target = favoriteTarget()
        FavoriteCollectionPickerDialog(
            categories = favoriteDialogCategories,
            options = favoriteDialogOptions,
            initialCategorySelection = favoriteDialogCategorySelection,
            initialCollectionSelection = favoriteDialogSelection,
            onDismiss = { showFavoriteDialog = false },
            onEdit = {
                showFavoriteDialog = false
                navigator.navigate(IFavoriteCategoryManageScreen())
            },
            onConfirm = { selectedCategories, selectedCollections ->
                scope.launch {
                    favoriteActions.applySelection(target, selectedCategories, selectedCollections) {
                        showFavoriteDialog = false
                    }
                }
            },
        )
    }

    favoriteActions.ConfirmationDialogs()

    catalogActionPost?.let { post ->
        val bookmarkEntry = postBookMarkEntries[post.pid.value.toLong()]
        val chapterState = progressCoordinator.chapterStates.value[post.pid.value.toLong()]
        CatalogBookMarkActionDialog(
            bookmarked = bookmarkEntry?.bookmarked == true,
            read = chapterState?.read == true,
            hasProgress = chapterState?.hasProgress == true,
            onDismiss = { catalogActionPost = null },
            onToggleBookMark = {
                catalogActionPost = null
                scope.launch {
                    val next = bookmarkEntry?.bookmarked != true
                    bookMarkRepository.setBookmarked(
                        targetType = BookMarkRepository.TargetType.ThreadPost,
                        parentId = tid.value.toLong(),
                        targetId = post.pid.value.toLong(),
                        title = post.title.ifBlank { i18n("（無標題）") },
                        bookmarked = next,
                    )
                    reloadPostBookMarks()
                    feedbackController.post(
                        if (next) i18n("已新增書籤") else i18n("已移除書籤"),
                        duration = AppFeedbackDuration.Short,
                    )
                }
            },
            onMarkRead = {
                catalogActionPost = null
                scope.launch {
                    progressCoordinator.setRead(
                        postId = post.pid.value.toLong(),
                        title = post.title.ifBlank { i18n("（無標題）") },
                        read = true,
                    )
                    feedbackController.post(
                        i18n("已標為已讀"),
                        duration = AppFeedbackDuration.Short
                    )
                }
            },
            onMarkUnread = {
                catalogActionPost = null
                scope.launch {
                    progressCoordinator.setRead(
                        postId = post.pid.value.toLong(),
                        title = post.title.ifBlank { i18n("（無標題）") },
                        read = false,
                    )
                    feedbackController.post(
                        i18n("已標為未讀"),
                        duration = AppFeedbackDuration.Short
                    )
                }
            },
            onClearHistory = {
                catalogActionPost = null
                scope.launch {
                    val wasPreserved = preserveRestoredProgress
                    preserveRestoredProgress = true
                    try {
                        persistenceCoordinator.reset {
                            snapshotWriter.reset()
                            lastReadingSnapshot = null
                            progressCoordinator.clearAll {
                                when (threadHistoryOrigin) {
                                    ReadHistoryRepository.ThreadHistoryOrigin.TagCatalog -> {
                                        catalogTagId?.let { readHistoryRepo.deleteTagCatalogThreadHistory(it) }
                                    }

                                    ReadHistoryRepository.ThreadHistoryOrigin.RssCatalog -> {
                                        catalogRssSubscriptionId?.let { readHistoryRepo.deleteRssCatalogThreadHistory(it) }
                                    }

                                    ReadHistoryRepository.ThreadHistoryOrigin.Direct -> {
                                        readHistoryRepo.deleteHistory(tid, threadType, authorId)
                                    }
                                }
                            }
                        }
                    } catch (error: Exception) {
                        preserveRestoredProgress = wasPreserved
                        throw error
                    }
                    feedbackController.post(
                        i18n("已清除全部閱讀紀錄"),
                        duration = AppFeedbackDuration.Short
                    )
                }
            },
        )
    }
}

@Composable
private fun ReaderSystemBars(useBrown: () -> Boolean) {
    val colors = YamiboTheme.colors
    SystemBarsEffect(
        statusBarColor = if (useBrown()) colors.brownDeep else colors.creamBackground,
        navigationBarColor = colors.creamBackground,
        priority = 20,
    )
}

@Composable
private fun ReaderCatalogPanelWithPosition(
    listState: LazyListState,
    readerEntries: List<ReaderListEntry>,
    pageByPid: Map<Long, Int>,
    initialPage: Int,
    singlePageCurrentPosition: ReaderCatalogCurrentPosition? = null,
    totalPages: Int,
    pageSize: Int,
    loadedPostsByPage: Map<Int, List<Post>>,
    bookmarkedPostIds: Set<Long>,
    readPostIds: Set<Long>,
    chapterStates: StateFlow<Map<Long, ChapterStateRepository.Entry>>,
    onPageOrPostClick: (Int, Post?) -> Unit,
    onDownload: () -> Unit,
    downloadEntriesByPage: Map<Int, DownloadQueueEntry>,
    onPostLongPress: (Post) -> Unit,
    drawerOpen: Boolean,
    onLoadPage: suspend (Int) -> Boolean,
) {
    val currentChapterStates by chapterStates.collectAsState()
    val currentPosition by remember(listState, readerEntries, pageByPid, initialPage, singlePageCurrentPosition) {
        derivedStateOf {
            singlePageCurrentPosition ?: calculateReaderCatalogCurrentPosition(
                listState = listState,
                readerEntries = readerEntries,
                pageByPid = pageByPid,
                initialPage = initialPage,
            )
        }
    }

    ReaderCatalogPanel(
        totalPages = totalPages,
        pageSize = pageSize,
        loadedPostsByPage = loadedPostsByPage,
        currentPage = currentPosition.page,
        currentPid = currentPosition.pid,
        bookmarkedPostIds = bookmarkedPostIds,
        readPostIds = readPostIds,
        downloadEntriesByPage = downloadEntriesByPage,
        chapterStates = currentChapterStates,
        onPageOrPostClick = onPageOrPostClick,
        onDownload = onDownload,
        onPostLongPress = onPostLongPress,
        drawerOpen = drawerOpen,
        onLoadPage = onLoadPage,
    )
}

private fun calculateReaderCatalogCurrentPosition(
    listState: LazyListState,
    readerEntries: List<ReaderListEntry>,
    pageByPid: Map<Long, Int>,
    initialPage: Int,
): ReaderCatalogCurrentPosition {
    val entry = centeredReaderEntryIndex(listState.layoutInfo, readerEntries)?.let { readerEntries[it] }
    return ReaderCatalogCurrentPosition(
        page = entry?.let { pageByPid[it.post.pid.value.toLong()] } ?: initialPage,
        pid = entry?.post?.pid,
    )
}

@Composable
private fun ThreadReaderMeasureHost(
    specs: List<SinglePageFooterMeasurementSpec>,
    poll: Poll?,
    widthPx: Int,
    networkActions: Boolean,
    linkContext: InAppLinkContext,
    onMeasured: (Map<String, Int>) -> Unit,
) {
    if (specs.isEmpty() || widthPx <= 0) return

    val latestOnMeasured by rememberUpdatedState(onMeasured)
    val measurementChannel = remember { Channel<Map<String, Int>>(capacity = Channel.CONFLATED) }
    DisposableEffect(measurementChannel) {
        onDispose { measurementChannel.close() }
    }
    LaunchedEffect(measurementChannel) {
        for (measurements in measurementChannel) {
            withFrameNanos { }
            latestOnMeasured(measurements)
        }
    }

    SubcomposeLayout(modifier = Modifier.size(0.dp)) { _ ->
        val constraints = Constraints(
            minWidth = 0,
            maxWidth = widthPx.coerceAtLeast(1),
            minHeight = 0,
            maxHeight = Constraints.Infinity,
        )
        // Share heights only within these exact constraints and this composition pass.
        val staticHeights = mutableMapOf<StaticFooterLayout, Int>()
        val measurements = buildMap {
            specs.forEach { spec ->
                val layout = spec.staticLayout()
                val knownHeight = layout?.let(staticHeights::get)
                if (knownHeight != null) {
                    put(spec.key, knownHeight)
                    return@forEach
                }
                val placeables = subcompose(spec.key) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        if (PostFooterSection.Navigation in spec.sections && spec.showTagAction) {
                            CommentBanner(text = i18n("查看標籤列表"), icon = "🏷️", onClick = {})
                        }
                        if (PostFooterSection.Navigation in spec.sections && spec.showCommentReaderAction) {
                            CommentBanner(text = i18n("點擊跳轉到評論區"), onClick = {})
                        }
                        val footerSections = spec.sections - PostFooterSection.Navigation
                        if (footerSections.isNotEmpty()) {
                            PostRenderer(
                                post = spec.post,
                                poll = poll,
                                bodyBlocks = emptyList(),
                                showHeader = false,
                                showFooter = true,
                                footerSections = footerSections,
                                footerRenderOptions = spec.renderOptions,
                                linkContext = linkContext,
                                verticalPadding = 0.dp,
                                networkActions = networkActions,
                                onVote = { true },
                                onLoadRateResults = { error("Measurement does not load ratings") },
                                onLoadVoters = { _, _ -> error("Measurement does not load voters") },
                                onRate = { _, _, _ -> },
                                onComment = {},
                                onReply = {},
                            )
                        }
                    }
                }.map { measurable -> measurable.measure(constraints) }
                val height = placeables.maxOfOrNull { it.height } ?: 0
                if (height > 0) {
                    put(spec.key, height)
                    if (layout != null) staticHeights[layout] = height
                }
            }
        }
        if (measurements.isNotEmpty()) measurementChannel.trySend(measurements)
        layout(0, 0) {}
    }
}

/** Observe without consuming. A tap must not replace a restored position or mark a chapter read. */
private suspend fun PointerInputScope.observeReaderScroll(
    listState: LazyListState,
    readerScrollSession: ReaderScrollSession,
    scope: CoroutineScope,
    onMoved: (dragging: Boolean) -> Unit,
    onScrollStarted: () -> Unit,
    recordCrossedIndices: (IntRange?) -> Unit,
    finishSession: suspend (Int) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial,
        )
        val gestureStartPosition =
            listState.firstVisibleItemIndex to
                listState.firstVisibleItemScrollOffset
        val hadActiveSession = readerScrollSession.activeGeneration() != null
        val gestureGeneration =
            readerScrollSession.start(gestureStartPosition.first)
        var exceededTouchSlop = false
        var pointerEvent = awaitPointerEvent(PointerEventPass.Initial)
        while (pointerEvent.changes.any { it.pressed }) {
            val trackedChange = pointerEvent.changes.firstOrNull { it.id == down.id }
            if (
                trackedChange != null &&
                (trackedChange.position - down.position).getDistance() > viewConfiguration.touchSlop
            ) {
                exceededTouchSlop = true
                onMoved(true)
            }
            pointerEvent = awaitPointerEvent(PointerEventPass.Initial)
        }
        val finalChange = pointerEvent.changes.firstOrNull { it.id == down.id }
        if (
            finalChange != null &&
            (finalChange.position - down.position).getDistance() > viewConfiguration.touchSlop
        ) {
            exceededTouchSlop = true
            onMoved(false)
        }
        readerScrollSession.scheduleIdle(scope) {
            if (!exceededTouchSlop) {
                delay(100.milliseconds)
                val delayedPosition =
                    listState.firstVisibleItemIndex to
                        listState.firstVisibleItemScrollOffset
                if (delayedPosition == gestureStartPosition && !hadActiveSession) {
                    readerScrollSession.cancel(gestureGeneration)
                    return@scheduleIdle
                }
                if (delayedPosition != gestureStartPosition) {
                    onScrollStarted()
                }
            } else {
                onScrollStarted()
            }

            var stableSamples = 0
            var sampleCount = 0
            var lastPosition: Pair<Int, Int>? = null
            while (
                readerScrollSession.isActive(gestureGeneration) &&
                stableSamples < 3 &&
                sampleCount < 40
            ) {
                delay(50.milliseconds)
                sampleCount += 1
                val currentPosition =
                    listState.firstVisibleItemIndex to
                        listState.firstVisibleItemScrollOffset
                recordCrossedIndices(readerScrollSession.observe(currentPosition.first))
                stableSamples = if (currentPosition == lastPosition) {
                    stableSamples + 1
                } else {
                    0
                }
                lastPosition = currentPosition
            }
            finishSession(gestureGeneration)
        }
    }
}
