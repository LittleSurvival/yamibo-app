package me.thenano.yamibo.yamibo_app.thread.reader

import YamiboIcons
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.ButtonDefaults.outlinedButtonColors
import androidx.compose.runtime.*
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import io.github.littlesurvival.YamiboForum
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ListPagination
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.page.ComicChapter
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.*
import me.thenano.yamibo.yamibo_app.components.systembars.SystemBarsEffect
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.tracking.ReadingTimeTracker
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.StatusBarScrollToTop
import me.thenano.yamibo.yamibo_app.repository.ChapterStateRepository
import me.thenano.yamibo.yamibo_app.repository.ContentCoverRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.download.DownloadStatus
import me.thenano.yamibo.yamibo_app.repository.download.DownloadTaskKey
import me.thenano.yamibo.yamibo_app.repository.download.MissingThreadImage
import me.thenano.yamibo.yamibo_app.repository.download.RssMangaChapterDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.TagMangaChapterDownloadKey
import me.thenano.yamibo.yamibo_app.repository.download.ThreadPageDownloadKey
import me.thenano.yamibo.yamibo_app.repository.forum.asComicChapters
import me.thenano.yamibo.yamibo_app.repository.forum.matchingChapters
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.repository.settings.EffectiveReadingModeSource
import me.thenano.yamibo.yamibo_app.repository.settings.ReadingMode
import me.thenano.yamibo.yamibo_app.repository.settings.TouchZoneLayout
import me.thenano.yamibo.yamibo_app.repository.settings.resolveEffectiveReadingMode
import me.thenano.yamibo.yamibo_app.repository.thread.CatalogImageStart
import me.thenano.yamibo.yamibo_app.repository.thread.catalogImageStart
import me.thenano.yamibo.yamibo_app.repository.thread.downloadedReaderAuthors
import me.thenano.yamibo.yamibo_app.repository.thread.matchesReaderImageSource
import me.thenano.yamibo.yamibo_app.repository.thread.positionOf
import me.thenano.yamibo.yamibo_app.repository.thread.readerImageSourceId
import me.thenano.yamibo.yamibo_app.repository.thread.readerImages
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.task.AppTaskDuplicatePolicy
import me.thenano.yamibo.yamibo_app.task.AppTaskKey
import me.thenano.yamibo.yamibo_app.thread.image.ImageContextMenu
import me.thenano.yamibo.yamibo_app.thread.image.ImageViewer
import me.thenano.yamibo.yamibo_app.thread.reader.components.manga.*
import me.thenano.yamibo.yamibo_app.thread.reader.components.thread.ReaderWriteReceipts.Destination
import me.thenano.yamibo.yamibo_app.util.buildImageRequest
import me.thenano.yamibo.yamibo_app.util.shareText
import me.thenano.yamibo.yamibo_app.util.state
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

// Saves outlive a reader screen and can overlap a newly opened reader for the same catalog.
private val mangaHistoryWriteMutex = Mutex()

private suspend fun <T> withMangaHistory(block: suspend () -> T): T =
    withContext(Dispatchers.Default) { mangaHistoryWriteMutex.withLock { block() } }

// Positions are captured on the UI thread before background persistence is queued.
private var lastMangaHistoryObservation = 0L
private fun nextMangaObservation(): Long = maxOf(currentTimeMillis(), lastMangaHistoryObservation + 1)
    .also { lastMangaHistoryObservation = it }

// Keep index shifts within LazyColumn's nearby-key map, even for chapters with hundreds of images.
private const val STRIP_PREFIX_CHUNK = 24
private const val STRIP_HEIGHT_CACHE_LIMIT = 128

private data class ImageReaderPageTarget(
    val threadId: Int,
    val page: Int,
    val layout: MangaPageLayout,
    val transitionSerial: Int,
    val directionOverride: Int = 0,
    val snap: Boolean = false,
)

@Suppress("DuplicatedCode")
@Composable
internal fun IImageReaderScreen.RenderImageReader() {
    val errorMessages = LocalForumErrorMessageResolver.current
    SystemBarsEffect(
        statusBarColor = Color.Black,
        navigationBarColor = Color.Black,
        priority = 20,
        darkStatusBarIcons = false,
        darkNavigationBarIcons = false,
    )
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val feedbackController = LocalAppFeedbackController.current
    val appTaskManager = LocalAppTaskManager.current
    val historyRepo = LocalReadHistoryRepository.current
    val contentCoverRepository = LocalContentCoverRepository.current
    val threadRepository = LocalThreadRepository.current
    val downloadRepository = LocalDownloadRepository.current
    val chapterStateRepository = LocalChapterStateRepository.current
    val platformContext = LocalPlatformContext.current
    val authRepository = LocalAuthRepository.current
    ReadingTimeTracker()

    val forumRepo = LocalForumRepository.current
    val smartCatalog = forumRepo.smartComics
    val smartMode = smartSeed != null && fid != null
    val isCatalogMode = tagId != null || rssSubscriptionId != null || smartMode
    val catalogTitle = tagName ?: rssTitle ?: remember(smartSeed) { smartSeed?.let(smartCatalog::workName) }
    val initialCatalogPage = tagPage ?: rssPage ?: 1
    val initialCatalogTotalPages = tagTotalPages ?: rssTotalPages
    val accountRevision by UserStore.accountRevisions.collectAsState()
    val initialCatalogThreads = remember(tagThreads, rssThreads, smartSeed) {
        (tagThreads ?: rssThreads)?.distinctBy { it.tid }?.asComicChapters() ?: listOfNotNull(smartSeed)
    }
    // Catalog responses omit author details. Preserve known metadata without inventing thread summaries.
    val summaries = remember(accountRevision) {
        mutableStateMapOf<ThreadId, ThreadSummary>().apply {
            for (row in tagThreads ?: rssThreads ?: smartNeighbors) put(row.tid, row)
        }
    }
    val knownAuthors = remember(accountRevision) {
        mutableStateMapOf<ThreadId, UserId>().apply {
            for ((id, row) in summaries) {
                if (row.author.uid.value > 0 && row.author.anonymous != true) put(id, row.author.uid)
            }
            authorId?.takeIf { it.value > 0 }?.let { put(tid, it) }
        }
    }

    // Catalog specific state (Tag Manga / RSS Search)
    var currentTagPage by remember { mutableStateOf(initialCatalogPage) }
    var currentTagTotalPages by remember { mutableStateOf(initialCatalogTotalPages) }
    var currentThreads by remember { mutableStateOf(initialCatalogThreads) }

    var activeTid by remember(tid) { mutableStateOf(tid) }

    // Computed properties for the currently active thread

    val currentThreadIndex: () -> Int = { currentThreads.indexOfFirst { it.tid == activeTid } }
    val chapterIndex = remember(currentThreads, activeTid) { currentThreadIndex() }
    val activeThread = currentThreads.getOrNull(chapterIndex)
    val activeTitle = activeThread?.title ?: threadTitle
    val activeAuthorId = knownAuthors[activeTid]
    val activeFid = summaries[activeTid]?.fid ?: fid

    val isMangaForum = remember(activeFid, isCatalogMode) { isCatalogMode || (activeFid?.let { YamiboForum.isMangaForum(it) } == true) }

    val mangaSettingsRepo = LocalMangaReaderSettingsRepository.current
    val imageReaderModeOverrideRepository = LocalImageReaderModeOverrideRepository.current
    val globalReadingMode = mangaSettingsRepo.readingMode.state()
    val tagLongStripEnabled by key(tagId, rssSubscriptionId) {
        val flow = remember {
            when {
                tagId != null -> imageReaderModeOverrideRepository.observeTagLongStrip(tagId)
                rssSubscriptionId != null -> imageReaderModeOverrideRepository.observeRssLongStrip(rssSubscriptionId)
                else -> flowOf(false)
            }
        }
        flow.collectAsState(when {
            tagId != null -> imageReaderModeOverrideRepository.isTagLongStripEnabled(tagId)
            rssSubscriptionId != null -> imageReaderModeOverrideRepository.isRssLongStripEnabled(rssSubscriptionId)
            else -> false
        })
    }
    val threadModeOverride by key(activeTid, activeAuthorId) {
        val flow = remember { imageReaderModeOverrideRepository.observeThreadMode(activeTid, activeAuthorId) }
        flow.collectAsState(imageReaderModeOverrideRepository.getThreadMode(activeTid, activeAuthorId))
    }
    val effectiveReadingMode = remember(globalReadingMode, tagLongStripEnabled, threadModeOverride) {
        resolveEffectiveReadingMode(
            global = globalReadingMode,
            catalogLongStrip = tagLongStripEnabled,
            threadOverride = threadModeOverride,
        )
    }
    val readingMode = effectiveReadingMode.mode
    val modeSource = effectiveReadingMode.source
    val showSeparators = mangaSettingsRepo.chapterSeparators.state() && isCatalogMode
    val touchZoneLayout = mangaSettingsRepo.touchZone.state()
    val reverseTouchZones = mangaSettingsRepo.reverseTouchZones.state()
    
    val firstPageAlone = mangaSettingsRepo.firstPageAlone.state()
    val isRtl = readingMode.isRtl
    var chapterStateRevision by remember { mutableIntStateOf(0) }
    var tagThreadChapterStates by remember { mutableStateOf<Map<Long, ChapterStateRepository.Entry>>(emptyMap()) }

    fun catalogChapterTargetType(): ChapterStateRepository.TargetType? = when {
        tagId != null -> ChapterStateRepository.TargetType.TagMangaThread
        rssSubscriptionId != null -> ChapterStateRepository.TargetType.RssSearchThread
        else -> null
    }

    fun catalogParentId(): Long? = when {
        tagId != null -> tagId.value.toLong()
        rssSubscriptionId != null -> rssSubscriptionId
        else -> null
    }

    suspend fun reloadTagThreadChapterStates() {
        val targetType = catalogChapterTargetType() ?: return
        val parentId = catalogParentId() ?: return
        tagThreadChapterStates = withContext(Dispatchers.Default) {
            chapterStateRepository.getEntriesByParent(targetType, parentId).associateBy { it.targetId }
        }
    }

    suspend fun syncTagMangaProgress(
        threadId: ThreadId, title: String, pageIndex: Int, totalPages: Int, forumPage: Int, forumPageCount: Int,
    ) {
        val targetType = catalogChapterTargetType() ?: return
        val parentId = catalogParentId() ?: return
        if (totalPages <= 0) return
        val imagePageIndex = pageIndex.coerceIn(0, totalPages - 1)
        val pageCount = forumPageCount.coerceAtLeast(1)
        val page = forumPage.coerceIn(1, pageCount)
        val fraction = (imagePageIndex + 1).toDouble() / totalPages
        val complete = page == pageCount && imagePageIndex == totalPages - 1
        val progressPercent = if (complete) 100 else ((page - 1 + fraction) * 100 / pageCount).toInt().coerceIn(1, 99)
        val existing = chapterStateRepository.getEntry(targetType, parentId, threadId.value.toLong())
        if (existing?.read == true && progressPercent < 100) return

        chapterStateRepository.upsertProgress(
            targetType = targetType,
            parentId = parentId,
            targetId = threadId.value.toLong(),
            title = title.ifBlank { i18n("（無標題）") },
            progressPercent = progressPercent,
            read = progressPercent >= 100,
            lastPageIndex = imagePageIndex,
            totalPages = totalPages,
        )
        withContext(Dispatchers.Main.immediate) { chapterStateRevision++ }
    }

    val isVerticalMode = readingMode == ReadingMode.SINGLE_TTB
    val isScrollMode = readingMode == ReadingMode.SCROLL_CONTINUOUS || readingMode == ReadingMode.SCROLL_GAP

    var adopted by remember(accountRevision) { mutableStateOf<MangaSegment?>(null) }
    var previousSegment by remember(accountRevision) { mutableStateOf<MangaSegment?>(null) }
    var nextSegment by remember(accountRevision) { mutableStateOf<MangaSegment?>(null) }
    var previousError by remember(accountRevision) { mutableStateOf<String?>(null) }
    var nextError by remember(accountRevision) { mutableStateOf<String?>(null) }
    var previousRequest by remember(activeTid) { mutableIntStateOf(0) }
    var nextRequest by remember(activeTid) { mutableIntStateOf(0) }
    val entry = adopted?.takeIf { it.tid == activeTid }
    // Inline images are intentionally omitted from saved navigation payloads. Keep them in
    // memory across window changes together with their cursor, scoped to this post and account.
    val inlinePost = postId != null && !isCatalogMode && linkedForumPage == null
    var actualImageList by if (inlinePost) {
        retain(accountRevision, tid, postId) { mutableStateOf(imageList) }
    } else {
        remember(activeTid, accountRevision) { mutableStateOf(entry?.images ?: if (activeTid == tid) imageList else emptyList()) }
    }
    var isLoadingImages by remember { mutableStateOf(actualImageList.isEmpty()) }
    var imageLoadError by remember(activeTid, accountRevision) { mutableStateOf<String?>(null) }
    var linkedPost by remember(accountRevision) { mutableStateOf(postId.takeIf { linkedForumPage != null }) }
    var actualPostId by remember(activeTid, accountRevision) { mutableStateOf(entry?.postId ?: postId.takeIf { activeTid == tid }) }
    var imageFloors by remember(activeTid, accountRevision) { mutableStateOf(entry?.floors.orEmpty()) }
    var sourcePage by remember(activeTid, accountRevision) { mutableIntStateOf(entry?.page ?: linkedForumPage?.takeIf { linkedPost != null && activeTid == tid } ?: offlinePage?.takeIf { it.tid == activeTid.value }?.page ?: 1) }
    var sourcePageCount by remember(activeTid, accountRevision) { mutableIntStateOf(entry?.pageCount ?: 1) }
    var sourceAuthor by remember(activeTid, accountRevision) { mutableStateOf(if (entry != null) entry.author else if (offlinePage?.tid == activeTid.value) offlinePage.authorId?.let(::UserId) else activeAuthorId.takeIf { smartMode && linkedPost == null }) }
    var usingOfflineFallback by remember(activeTid) { mutableStateOf(false) }
    var skipTextAnchor by remember(activeTid) { mutableStateOf(false) }
    var passiveImageIndex by remember(activeTid) { mutableStateOf<Int?>(null) }
    var suppressedChapterPosition by remember(accountRevision, activeTid) { mutableStateOf<Pair<Int, Int>?>(null) }
    val pendingUnread = remember(accountRevision) { mutableStateMapOf<ThreadId, Long>() }
    val chapterMarkTimes = remember(accountRevision) { MutableStateFlow(emptyMap<ThreadId, Long>()) }
    var startFromLastPage by remember { mutableStateOf(false) }
    var restoreHistoryForActiveThread by remember { mutableStateOf(loadHistory) }
    var pageTurnDirection by remember { mutableIntStateOf(0) }
    var pageTransitionSerial by remember { mutableIntStateOf(0) }

    /** State */
    var showOverlay by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showTouchZonePreview by remember { mutableStateOf(false) }
    var showContextMenu by remember { mutableStateOf(false) }
    var showDownloadedRefreshConfirm by remember { mutableStateOf(false) }
    var isDownloadedTagChapter by remember { mutableStateOf(false) }
    var observedDownloadedTagChapter by remember { mutableStateOf<Boolean?>(null) }
    var contextMenuImageUrl by remember { mutableStateOf("") }
    // Tag Catalog State
    var showCatalog by remember { mutableStateOf(false) }
    val tagRepository = LocalTagRepository.current
    val rssRepository = LocalRssSearchSubscriptionRepository.current
    val loadedThreadsByPage = remember(accountRevision) { mutableStateMapOf<Int, List<ComicChapter>>() }

    var downloadSelection by remember { mutableStateOf(false) }
    var catalogVerified by remember(smartSeed) { mutableStateOf(false) }
    var comicProgressRevision by remember { mutableIntStateOf(0) }
    var smartRevision by remember { mutableIntStateOf(0) }
    var smartDescending by remember { mutableStateOf(false) }
    var smartLoading by remember { mutableStateOf(false) }
    var smartError by remember { mutableStateOf<String?>(null) }
    var offlineCatalogReady by remember(accountRevision) { mutableStateOf(!smartMode || !offlineOnly) }
    LaunchedEffect(smartSeed, fid, smartRevision, accountRevision) {
        if (smartSeed == null || fid == null) return@LaunchedEffect
        if (offlineOnly) {
            val saved = authRepository.currentUser()?.user?.uid?.let { smartCatalog.savedWork(it, fid, smartSeed.tid) }
            currentThreads = saved?.members.orEmpty().ifEmpty {
                val matching = smartNeighbors.matchingChapters(fid, smartSeed, knownAuthors[smartSeed.tid])
                smartCatalog.chapters(smartSeed, matching)
            }
            val missing = currentThreads.mapTo(mutableSetOf()) { it.tid } - knownAuthors.keys
            knownAuthors.putAll(downloadRepository.downloadedReaderAuthors(missing))
            if (sourcePage == 1 && sourceAuthor == null && offlinePage?.tid != activeTid.value) {
                sourceAuthor = knownAuthors[activeTid]
            }
            catalogVerified = saved?.completeAt != null
            offlineCatalogReady = true
            return@LaunchedEffect
        }
        smartLoading = true
        catalogVerified = false
        smartError = null
        fun display(chapters: List<ComicChapter>) {
            val displayed = currentThreads.firstOrNull { it.tid == activeTid }
            currentThreads = if (displayed == null || chapters.any { it.tid == activeTid }) chapters
                else smartCatalog.chapters(smartSeed, chapters + displayed)
        }
        try {
            val result = smartCatalog.load(fid, smartSeed, smartNeighbors, forumRepo, authRepository,
                refresh = smartRevision > 0, onCached = ::display, onVerified = { catalogVerified = true },
                reverse = smartDescending,
                seedAuthorId = authorId)
            when (result) {
                is YamiboResult.Success -> display(result.value)
                else -> smartError = errorMessages.resolve(result)
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            smartError = error.message ?: i18n("無法載入閱讀目錄")
        } finally {
            smartLoading = false
        }
    }

    val comicProgress by produceState(emptyMap(), showCatalog, currentThreads, comicProgressRevision, accountRevision) {
        if (showCatalog && smartMode) {
            val owner = authRepository.currentUser()?.user?.uid
            value = owner?.let { smartCatalog.progress(it, fid, currentThreads.map { chapter -> chapter.tid }) }.orEmpty()
        }
    }

    suspend fun loadCatalogPage(page: Int, preferCache: Boolean = false): List<ComicChapter>? {
        val rows: List<ThreadSummary>
        val pagination: ListPagination?
        when {
            tagId != null -> {
                val cached = if (preferCache || offlineOnly) tagRepository.getCachedTagPage(tagId, page) else null
                val result = cached ?: if (offlineOnly) return null else when (val response = tagRepository.fetchTagPage(tagId, page)) {
                    is YamiboResult.Success -> response.value
                    else -> return null
                }
                rows = result.content.threads
                pagination = result.pagination
            }
            rssSubscriptionId != null -> {
                val cached = if (preferCache || offlineOnly) rssRepository.getCachedCatalogPage(rssSubscriptionId, page) else null
                val result = cached ?: if (offlineOnly) return null else rssRepository.getCatalogPage(rssSubscriptionId, page) ?: return null
                rows = result.threads
                pagination = result.pagination
            }
            else -> return null
        }
        if (pagination != null) {
            if (pagination.page != page) return null
            currentTagTotalPages = pagination.totalPages ?: when (pagination.hasMore) {
                true -> maxOf(currentTagTotalPages ?: page, page + 1)
                false -> page
                null -> currentTagTotalPages
            }
        }
        for (row in rows) {
            summaries[row.tid] = row
            if (row.author.uid.value > 0 && row.author.anonymous != true) knownAuthors[row.tid] = row.author.uid
        }
        return rows.distinctBy { it.tid }.asComicChapters().also { loadedThreadsByPage[page] = it }
    }

    LaunchedEffect(showCatalog, tagId, rssSubscriptionId, chapterStateRevision) {
        if (showCatalog) {
            reloadTagThreadChapterStates()
        }
    }

    LaunchedEffect(currentTagPage, currentThreads) {
        if (currentThreads.isNotEmpty()) {
            loadedThreadsByPage[currentTagPage] = currentThreads
        }
    }

    LaunchedEffect(tagId, rssSubscriptionId, currentTagPage) {
        if (!offlineOnly && isCatalogMode && currentThreads.isEmpty()) {
            val result = loadCatalogPage(currentTagPage, preferCache = true)
            if (result != null) {
                currentThreads = result
                val idx = currentThreads.indexOfFirst { it.tid == activeTid }
                if (idx == -1 && currentThreads.isNotEmpty() && activeTid.value == 0) { // Only fallback if dummy tid
                    activeTid = currentThreads.first().tid
                }
            } else {
                feedbackController.post(i18n("無法載入閱讀目錄"))
            }
        }
    }
    
    var exhaustedBefore by remember(accountRevision, activeTid, sourcePage, sourceAuthor) { mutableStateOf(false) }
    var exhaustedAfter by remember(accountRevision, activeTid, sourcePage, sourceAuthor) { mutableStateOf(false) }
    var emptyChapters by remember(accountRevision, smartRevision, offlineOnly) { mutableStateOf(emptySet<ThreadId>()) }
    val catalogIds = remember(currentThreads) { currentThreads.mapTo(hashSetOf()) { it.tid } }
    val (previousChapter, nextChapter) = remember(currentThreads, chapterIndex, emptyChapters) {
        if (chapterIndex < 0) null to null else {
            val previous = currentThreads.subList(0, chapterIndex).lastOrNull { it.tid !in emptyChapters }
            val next = currentThreads.subList(chapterIndex + 1, currentThreads.size).firstOrNull { it.tid !in emptyChapters }
            previous to next
        }
    }
    fun neighboringCatalogPage(forward: Boolean): Int? {
        if (smartMode) return null
        val direction = if (forward) 1 else -1
        var page = currentTagPage + direction
        while (page in 1..(currentTagTotalPages ?: currentTagPage)) {
            val cached = loadedThreadsByPage[page] ?: return page
            if (cached.any { other -> other.tid !in emptyChapters && other.tid !in catalogIds }) return page
            page += direction
        }
        return null
    }
    val beforeCatalog = neighboringCatalogPage(false)
    val afterCatalog = neighboringCatalogPage(true)
    val hasPrevChapter = isCatalogMode && (previousSegment != null || sourcePage > 1 && !exhaustedBefore || previousChapter != null || beforeCatalog != null)
    val hasNextChapter = isCatalogMode && (nextSegment != null || sourcePage < sourcePageCount && !exhaustedAfter || nextChapter != null || afterCatalog != null)
    val awaitingCatalog = smartMode && smartLoading
    fun hasSeparator(forward: Boolean): Boolean {
        if (!showSeparators) return false
        val neighbor = if (forward) nextSegment else previousSegment
        return neighbor?.let { it.tid != activeTid } ?: (!awaitingCatalog && !(if (forward) hasNextChapter else hasPrevChapter))
    }
    fun hasLeadingStripItem() = hasSeparator(false) ||
        previousSegment == null && (awaitingCatalog || hasPrevChapter)

    val scrollListState = rememberLazyListState()
    var currentPage by if (inlinePost) {
        retain(accountRevision, tid, postId) { mutableIntStateOf(initialPage - 1) }
    } else {
        remember { mutableIntStateOf(initialPage - 1) }
    }
    fun layoutFor(segment: MangaSegment? = null): MangaPageLayout {
        val mode = if (segment == null || segment.tid == activeTid) readingMode else {
            val author = segment.author ?: knownAuthors[segment.tid]
            resolveEffectiveReadingMode(
                globalReadingMode, tagLongStripEnabled,
                imageReaderModeOverrideRepository.getThreadMode(segment.tid, author),
            ).mode
        }
        return MangaPageLayout(mode, firstPageAlone && (segment?.page ?: sourcePage) == 1)
    }
    val pageLayout = layoutFor()
    var separatorForward by remember(readingMode, showSeparators, activeTid, sourcePage) { mutableStateOf<Boolean?>(null) }
    fun pagerPosition() = when (separatorForward) {
        true -> actualImageList.size
        false -> -1
        null -> layoutFor().first(currentPage, actualImageList.size)
    }
    fun turnTarget(forward: Boolean) = pageLayout.turn(pagerPosition(), actualImageList.size, forward)
    // Only trim images behind the first visible image. The center can be many small images ahead.
    var stripHead by remember { mutableIntStateOf(0) }
    fun headFor(first: Int) = if (isCatalogMode) ((first - STRIP_PREFIX_CHUNK).coerceAtLeast(0) / STRIP_PREFIX_CHUNK) * STRIP_PREFIX_CHUNK else 0
    fun stripIndex(localIndex: Int): Int {
        if (stripHead > 0) return (localIndex - stripHead).coerceAtLeast(0)
        val previous = previousSegment
        val leadingSlot = isCatalogMode && actualImageList.isNotEmpty() && hasLeadingStripItem()
        return (previous?.images?.size ?: 0).coerceAtMost(STRIP_PREFIX_CHUNK) + (if (leadingSlot) 1 else 0) + localIndex
    }

    fun stripKeyPrefix(tid: ThreadId, page: Int) = "image:${tid.value}:$page:"
    fun localStripIndex(key: Any?, tid: ThreadId, page: Int): Int? {
        val prefix = stripKeyPrefix(tid, page)
        return (key as? String)?.takeIf { it.startsWith(prefix) }?.substring(prefix.length)?.toIntOrNull()
    }

    var stripForward by remember(readingMode) { mutableStateOf(true) }
    var userScrollingStrip by remember(readingMode) { mutableStateOf(false) }
    var pendingScrollRestore by remember(activeTid, sourcePage, readingMode) { mutableStateOf<Pair<Int, Int>?>(null) }
    fun restoreStripImage(index: Int, offset: Int = 0) {
        if (!isScrollMode || actualImageList.isEmpty()) return
        val localIndex = index.coerceIn(actualImageList.indices)
        stripHead = headFor(localIndex)
        val image = actualImageList[localIndex]
        pendingScrollRestore = if (offset != 0 && !MissingThreadImage.isReaderUri(image)) localIndex to offset else null
        scrollListState.requestScrollToItem(stripIndex(localIndex))
    }

    var retryTrigger by remember { mutableIntStateOf(0) }
    var forceNetworkLoadTrigger by remember { mutableIntStateOf(0) }

    var snapNextTransition by remember { mutableStateOf(false) }

    fun activeTagMangaDownloadKey(): TagMangaChapterDownloadKey? {
        val currentTagId = tagId ?: return null
        return TagMangaChapterDownloadKey(
            tagId = currentTagId.value,
            tid = activeTid.value,
            authorId = activeAuthorId?.value,
        )
    }

    fun activeRssMangaDownloadKey(): RssMangaChapterDownloadKey? {
        val currentSubscriptionId = rssSubscriptionId ?: return null
        return RssMangaChapterDownloadKey(
            subscriptionId = currentSubscriptionId,
            tid = activeTid.value,
            authorId = activeAuthorId?.value,
        )
    }

    fun activeCatalogDownloadKey(): DownloadTaskKey? =
        activeTagMangaDownloadKey() ?: activeRssMangaDownloadKey()

    val catalogDownloadKey = activeCatalogDownloadKey()
    val catalogChapterDownloaded = if (catalogDownloadKey == null) false else {
        val queue = downloadRepository.queue.collectAsState()
        val downloaded by remember(queue, catalogDownloadKey) {
            derivedStateOf(structuralEqualityPolicy()) {
                queue.value.any { it.key == catalogDownloadKey && it.status == DownloadStatus.Downloaded }
            }
        }
        downloaded
    }
    LaunchedEffect(catalogChapterDownloaded, activeTid, activeAuthorId, tagId, rssSubscriptionId) {
        if (observedDownloadedTagChapter == false && catalogChapterDownloaded) {
            feedbackController.post(i18n("下載完成"))
        }
        observedDownloadedTagChapter = catalogChapterDownloaded
    }

    LaunchedEffect(accountRevision, activeTid, sourcePage, skipTextAnchor, retryTrigger, forceNetworkLoadTrigger, offlineCatalogReady) {
        if (!offlineCatalogReady) return@LaunchedEffect
        if (actualImageList.isEmpty()) {
            isLoadingImages = true
            imageLoadError = null

            val unreadRequestedAt = pendingUnread[activeTid]
            val (catalogHistory, savedImage, resetAt) = if (restoreHistoryForActiveThread && isCatalogMode) {
                withMangaHistory {
                    val tid = activeTid
                    historyRepo.catalogImageStart(tid, activeAuthorId, tagId, rssSubscriptionId, unreadRequestedAt) {
                        if (smartMode) authRepository.currentUser()?.user?.uid?.let {
                            smartCatalog.chapterProgress(it, fid, tid)?.takeIf { row -> row.imageCount == 0L }?.observedAt
                        } else null
                    }
                }
            } else CatalogImageStart()
            val anchor = savedImage?.anchor?.takeIf {
                it.scopeAuthor == null || it.scopeAuthor == activeAuthorId || isCatalogMode && !smartMode && activeAuthorId == null
            }
            val downloadKey = activeCatalogDownloadKey()
            if (downloadKey != null && sourcePage == 1 && linkedPost == null) {
                val result = loadCatalogMangaSegment(
                    activeTid, activeAuthorId, downloadKey, currentTagPage, currentThreads,
                    downloadRepository, threadRepository, offlineOnly,
                    allowLegacy = anchor == null || anchor.forumPage == 1,
                    forceNetwork = forceNetworkLoadTrigger != 0,
                )
                if (result !is YamiboResult.Success) {
                    imageLoadError = errorMessages.resolve(result)
                    isLoadingImages = false
                    return@LaunchedEffect
                }
                val segment = result.value
                if (segment != null) {
                    if (segment.images.isEmpty()) {
                        isLoadingImages = false
                        return@LaunchedEffect
                    }
                    actualPostId = segment.postId
                    imageFloors = segment.floors
                    sourceAuthor = segment.author
                    sourcePageCount = segment.pageCount
                    actualImageList = segment.images
                    isDownloadedTagChapter = segment.downloadedChapter
                    currentPage = currentPage.coerceIn(actualImageList.indices)
                    if (startFromLastPage) currentPage = actualImageList.lastIndex
                    var restoreIndex = currentPage
                    var restoreOffset = 0
                    val archiveIndex = anchor?.let { position ->
                        imageFloors.positionOf(position) ?: segment.images.indices.singleOrNull { index ->
                            val url = segment.images[index]
                            matchesReaderImageSource(url, readerImageSourceId(url), position.sourceId)
                        }
                    }
                    val saved = if (archiveIndex != null) savedImage else catalogHistory
                    saved?.mangaRestorePosition(imageFloors, segment.images.size, catalog = true, archiveIndex)?.let {
                        snapNextTransition = true
                        currentPage = it.page
                        restoreIndex = it.firstIndex
                        restoreOffset = it.offset
                    }
                    restoreStripImage(restoreIndex, restoreOffset)
                    startFromLastPage = false
                    restoreHistoryForActiveThread = false
                    isLoadingImages = false
                    forceNetworkLoadTrigger = 0
                    return@LaunchedEffect
                }
            }
            
            val recentText = if (smartMode && restoreHistoryForActiveThread) withContext(Dispatchers.Default) {
                historyRepo.getLatestTextPosition(activeTid)
            } else null
            val newerText = recentText?.takeIf { it.lastVisitTime > maxOf(savedImage?.lastVisitTime ?: 0L, resetAt ?: 0L) }
            val textAnchor = newerText?.takeIf {
                !skipTextAnchor && activeAuthorId != null && (it.floorAuthor ?: it.authorId) == activeAuthorId
            }
            if ((textAnchor != null || anchor != null) && !usingOfflineFallback &&
                (fromModeSwitch || !offlineOnly || offlinePage?.tid != activeTid.value)) {
                sourceAuthor = if (textAnchor != null) textAnchor.authorId else anchor?.scopeAuthor
                val targetPage = textAnchor?.page ?: checkNotNull(anchor).forumPage
                if (sourcePage != targetPage) {
                    sourcePage = targetPage
                    return@LaunchedEffect
                }
            }
            suspend fun processThreadResult(threadPage: ThreadPage?) {
                if (threadPage != null) {
                    val p = threadPage.posts.firstOrNull()
                    if (p != null) {
                        actualPostId = p.pid
                        imageFloors = withContext(Dispatchers.Default) { threadPage.readerImages(activeAuthorId ?: sourceAuthor) }
                        val linkedIndex = linkedPost?.let { pid -> imageFloors.indexOfFirst { it.pid == pid } }
                        if (linkedIndex == -1) {
                            navigator.replace(IThreadReaderScreen(activeTid, activeTitle, initialPage = sourcePage, targetPid = linkedPost))
                            return
                        }
                        val textIndex = linkedIndex ?: textAnchor?.let { text ->
                            val exact = imageFloors.indexOfFirst {
                                it.pid == text.postId && matchesReaderImageSource(it.url, readerImageSourceId(it.url), text.imageSource) && it.occurrence == text.imageOccurrence
                            }
                            exact.takeIf { it >= 0 } ?: imageFloors.indexOfFirst { it.pid == text.postId }.takeIf { it >= 0 }
                        }
                        if (textAnchor != null && textIndex == null && anchor != null &&
                            (sourcePage != anchor.forumPage || sourceAuthor != anchor.scopeAuthor)) {
                            skipTextAnchor = true
                            sourceAuthor = anchor.scopeAuthor
                            sourcePage = anchor.forumPage
                            return
                        }
                        actualImageList = imageFloors.map { it.url }
                        sourcePageCount = threadPage.pagination.totalPages
                        isDownloadedTagChapter = false
                        
                        // Coerce the initial page against the actual loaded bounds now
                        currentPage = currentPage.coerceIn(0, actualImageList.lastIndex.coerceAtLeast(0))

                        if (startFromLastPage && actualImageList.isNotEmpty()) {
                            snapNextTransition = true
                            currentPage = actualImageList.size - 1
                            restoreStripImage(currentPage)
                        } else if (textIndex != null) {
                            linkedPost = null
                            currentPage = textIndex
                            snapNextTransition = true
                            restoreStripImage(textIndex)
                        } else if (restoreHistoryForActiveThread) {
                            var didRestore = false

                            fun onRestoreScrollListState(history: ReadHistoryRepository.AnyReadingHistory) {
                                val position = history.mangaRestorePosition(imageFloors, actualImageList.size, isCatalogMode)
                                    ?: return
                                snapNextTransition = true
                                currentPage = position.page
                                restoreStripImage(position.firstIndex, position.offset)
                                didRestore = true
                            }

                            if (catalogHistory != null) {
                                val matchedImage = savedImage?.takeIf { anchor != null && anchor.forumPage == sourcePage }
                                onRestoreScrollListState(matchedImage ?: catalogHistory)
                            }
                            if (!didRestore) {
                                val history = savedImage ?: historyRepo.getImagePosition(p.pid)?.takeIf { resetAt == null || it.lastVisitTime > resetAt }
                                if (history != null) {
                                    onRestoreScrollListState(history)
                                }
                            }
                            
                            if (!didRestore) restoreStripImage(currentPage)
                        } else {
                            restoreStripImage(currentPage)
                        }
                    }
                    if (resetAt != null && savedImage == null && newerText == null) {
                        suppressedChapterPosition = sourcePage to currentPage
                    }
                    passiveImageIndex = if (smartMode && (newerText != null || savedImage?.anchor != null)) currentPage else null
                    startFromLastPage = false
                    restoreHistoryForActiveThread = false
                    isLoadingImages = false
                } else {
                    isLoadingImages = false
                }
            }

            val link = linkedPost
            val loaded = loadOpeningMangaPage(
                threads = threadRepository,
                downloads = downloadRepository,
                tid = activeTid,
                author = sourceAuthor,
                page = sourcePage,
                linkedPost = link,
                allowFullView = textAnchor == null && anchor == null && sourcePage == 1,
                offlineOnly = offlineOnly,
                fallback = offlinePage.takeIf { fromModeSwitch && !usingOfflineFallback },
                forceNetwork = forceNetworkLoadTrigger != 0,
                openerOnly = smartMode && sourcePage == 1 && anchor == null && textAnchor == null,
                onFailure = { imageLoadError = errorMessages.resolve(it) },
            )
            when (loaded) {
                is MangaPageLoad.RetryOffline -> {
                    usingOfflineFallback = true
                    sourceAuthor = loaded.key.authorId?.let(::UserId)
                    if (sourcePage == loaded.key.page) retryTrigger++ else sourcePage = loaded.key.page
                    return@LaunchedEffect
                }
                is MangaPageLoad.Page -> {
                    sourceAuthor = loaded.author
                    val opener = loaded.body?.thread?.author
                    if (opener != null && activeAuthorId == null && opener.uid.value > 0 && opener.anonymous != true) {
                        knownAuthors[activeTid] = opener.uid
                    }
                    processThreadResult(loaded.body)
                    if (link != null) return@LaunchedEffect
                }
            }
            forceNetworkLoadTrigger = 0
        }
    }

    var lastImageSnapshot by remember(accountRevision, activeTid) { mutableStateOf<ReadHistoryRepository.ImageReadingHistory?>(null) }
    val historyWrites = remember(accountRevision, activeTid) { MangaHistoryWrites() }
    val currentHistorySaver by rememberUpdatedState(@DontMemoize {
        if (suppressedChapterPosition != (sourcePage to currentPage) &&
            (isMangaForum || isCatalogMode) && actualImageList.isNotEmpty() && !restoreHistoryForActiveThread && pendingScrollRestore == null && passiveImageIndex != currentPage) {
            val isScroll = readingMode == ReadingMode.SCROLL_CONTINUOUS || readingMode == ReadingMode.SCROLL_GAP
            val first = if (isScroll) scrollListState.layoutInfo.visibleItemsInfo.firstOrNull {
                localStripIndex(it.key, activeTid, sourcePage) != null
            } else null
            val firstPage = first?.let { localStripIndex(it.key, activeTid, sourcePage) }
            val finalIdx = firstPage?.plus(if (isCatalogMode) 1 else 0)
            // A negative offset preserves the sliver of the previous segment above this chapter.
            val finalOffset = first?.let { scrollListState.layoutInfo.viewportStartOffset - it.offset }
            val snapshotPage = currentPage
            val total = actualImageList.size
            // A visit to the final pair also completes a chapter with an even image count.
            val displayPage = pageLayout.pages(snapshotPage.coerceIn(0, total - 1), total).last
            passiveImageIndex = null
            suppressedChapterPosition = null
            val activeTidSnap = activeTid
            val postIdSnap = actualPostId
            val capturedAt = nextMangaObservation()
            val imageAnchor = imageFloors.getOrNull(displayPage)?.let {
                ReadHistoryRepository.ImageAnchor(it.pid, readerImageSourceId(it.url), it.occurrence, sourcePage, sourceAuthor)
            }
            val imageSnapshot = if (isCatalogMode && postIdSnap != null && imageAnchor != null) {
                ReadHistoryRepository.ImageReadingHistory(postIdSnap, activeTidSnap, displayPage,
                    total, finalIdx, finalOffset, capturedAt, imageAnchor)
            } else null
            // A partial retry must retain the original timestamp linking image and catalog rows.
            val previous = lastImageSnapshot
            val unchanged = imageSnapshot != null && previous?.copy(lastVisitTime = capturedAt) == imageSnapshot
            val observedAt = if (unchanged) previous.lastVisitTime else capturedAt
            if (imageSnapshot != null && !unchanged) lastImageSnapshot = imageSnapshot
            val capturedSourcePage = sourcePage
            val capturedSourcePages = sourcePageCount
            val capturedRevision = accountRevision
            val capturedOwner = authRepository.currentUser()?.user?.uid
            val tagPageSnap = currentTagPage
            val currentCoverSnap = (actualImageList.getOrNull(1) ?: actualImageList.getOrNull(0))
                ?.takeUnless(MissingThreadImage::isReaderUri)

            suspend fun persistSnapshot() {
                if (authRepository.currentUser()?.user?.uid != capturedOwner || UserStore.accountRevisions.value != capturedRevision) return
                if ((chapterMarkTimes.value[activeTidSnap] ?: 0L) >= observedAt) return
                if (smartMode && capturedOwner != null &&
                    (smartCatalog.chapterProgress(capturedOwner, fid, activeTidSnap)?.observedAt ?: 0L) > observedAt) return
                val latestCatalog = when {
                    tagId != null -> historyRepo.getTagMangaReaderModeHistoryPosition(tagId)
                    rssSubscriptionId != null -> historyRepo.getRssSearchReaderModeHistoryPosition(rssSubscriptionId)
                    else -> null
                }
                historyWrites.commit(observedAt) {
                    val point = imageSnapshot?.copy(lastVisitTime = observedAt)
                    if (point != null) save(Destination.History) { historyRepo.saveImagePosition(point) }
                    if (latestCatalog != null && latestCatalog.lastVisitTime > observedAt) return@commit
                    if (tagId != null && tagName != null) {
                        if (currentCoverSnap != null) save(Destination.Cover) {
                            contentCoverRepository.setAutomaticCover(
                                ContentCoverRepository.Key(ContentCoverRepository.TargetType.TagManga, tagId.value.toLong()),
                                currentCoverSnap,
                            )
                        }
                        save(Destination.Tag) {
                            historyRepo.saveTagMangaReaderModeHistory(
                                ReadHistoryRepository.TagMangaReadingHistory(
                                    tagId = tagId,
                                    tagName = tagName,
                                    tagPage = tagPageSnap,
                                    threadId = activeTidSnap,
                                    threadTitle = activeTitle,
                                    threadImagePageIndex = displayPage,
                                    threadImageTotalPages = total.coerceAtLeast(1),
                                    firstVisibleItemIndex = finalIdx,
                                    firstVisibleItemOffset = finalOffset,
                                    lastVisitTime = observedAt,
                                    coverUrl = currentCoverSnap,
                                )
                            )
                        }
                    } else if (rssSubscriptionId != null && catalogTitle != null) {
                        if (currentCoverSnap != null) save(Destination.Cover) {
                            contentCoverRepository.setAutomaticCover(
                                ContentCoverRepository.Key(ContentCoverRepository.TargetType.RssSearch, rssSubscriptionId),
                                currentCoverSnap,
                            )
                        }
                        save(Destination.Rss) {
                            historyRepo.saveRssSearchReaderModeHistory(
                                ReadHistoryRepository.RssSearchReadingHistory(
                                    subscriptionId = rssSubscriptionId,
                                    subscriptionTitle = catalogTitle,
                                    subscriptionQuery = rssQuery ?: catalogTitle,
                                    subscriptionPage = tagPageSnap,
                                    threadId = activeTidSnap,
                                    threadTitle = activeTitle,
                                    threadImagePageIndex = displayPage,
                                    threadImageTotalPages = total.coerceAtLeast(1),
                                    firstVisibleItemIndex = finalIdx,
                                    firstVisibleItemOffset = finalOffset,
                                    lastVisitTime = observedAt,
                                    coverUrl = currentCoverSnap,
                                )
                            )
                        }
                    } else {
                        if (isMangaForum && postIdSnap != null) {
                            if (point == null) save(Destination.History) {
                                historyRepo.saveImagePosition(
                                    ReadHistoryRepository.ImageReadingHistory(
                                        postIdSnap, activeTidSnap, displayPage, total, finalIdx, finalOffset, observedAt, imageAnchor,
                                    )
                                )
                            }
                            // The smart catalog visit refers to the image row by timestamp.
                            if (saved(Destination.History) && smartMode && capturedOwner != null &&
                                authRepository.currentUser()?.user?.uid == capturedOwner) {
                                save(Destination.Chapters) {
                                    smartCatalog.recordVisit(capturedOwner, fid, activeTidSnap, observedAt, capturedSourcePage,
                                        capturedSourcePages, displayPage, total)
                                    withContext(Dispatchers.Main.immediate) { comicProgressRevision++ }
                                }
                            }
                        }
                        return@commit
                    }
                    save(Destination.Chapters) {
                        syncTagMangaProgress(activeTidSnap, activeTitle, displayPage, total, capturedSourcePage, capturedSourcePages)
                    }
                }
            }
            if (!historyWrites.saved(observedAt)) appTaskManager.launch(
                key = AppTaskKey("reader-history:${activeTidSnap.value}"),
                duplicatePolicy = AppTaskDuplicatePolicy.AllowParallel,
                // Each lifecycle flush must get its own attempt if a pending task fails.
                instanceId = "${tagPageSnap}:${snapshotPage}:${capturedAt}",
            ) {
                withMangaHistory { persistSnapshot() }
            }
        }
    })

    DisposableEffect(Unit) {
        onDispose { currentHistorySaver() }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                currentHistorySaver()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(activeTid, sourcePage, currentPage, currentTagPage, pageLayout) {
        delay(2.seconds)
        currentHistorySaver()
    }

    /** Animated zoom state */
    val scaleAnim = remember { Animatable(1f) }
    // The inline viewer opens a specific post. A normal comic only needs extra detail on zoom.
    val inspectImage by remember(postId, scaleAnim) {
        derivedStateOf { postId != null || scaleAnim.value > 1.05f }
    }
    val imageZoom = remember(scaleAnim) { { scaleAnim.value } }
    val offsetXAnim = remember { Animatable(0f) }
    val offsetYAnim = remember { Animatable(0f) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var pageDragOffset by remember { mutableFloatStateOf(0f) }
    val hasPageDragOffset by remember { derivedStateOf { pageDragOffset != 0f } }
    var pageDragTarget by remember { mutableStateOf<Int?>(null) }
    var isPageDragSettling by remember { mutableStateOf(false) }
    var committedPageOverlay by remember { mutableStateOf<Int?>(null) }
    val readyPreviewImages = remember { mutableSetOf<String>() }
    var settlingCommitTarget by remember { mutableStateOf<Int?>(null) }
    val pageAnimationOwner = remember { ImagePageAnimationOwner() }

    fun clearPageDrag() {
        pageDragOffset = 0f
        pageDragTarget = null
        committedPageOverlay = null
        readyPreviewImages.clear()
        settlingCommitTarget = null
        isPageDragSettling = false
    }

    fun cancelPageDrag() {
        pageAnimationOwner.cancel()
        clearPageDrag()
    }

    DisposableEffect(readingMode, firstPageAlone, accountRevision) {
        onDispose { cancelPageDrag() }
    }

    LaunchedEffect(readingMode) {
        if (isScrollMode && actualImageList.isNotEmpty() && !restoreHistoryForActiveThread && pendingScrollRestore == null) {
            restoreStripImage(currentPage)
        }
    }

    var displayedImage by remember(activeTid, sourcePage, accountRevision) { mutableStateOf<String?>(null) }
    var readyBaseImages by remember { mutableStateOf(emptySet<String>()) }
    if (!isScrollMode && containerSize.width > 0 && containerSize.height > 0) {
        val viewport = containerSize
        val visible by rememberUpdatedState(pageLayout.pages(currentPage, actualImageList.size).map { actualImageList[it] })
        val neighbors by rememberUpdatedState(buildMap {
            for (forward in listOf(false, true)) {
                val target = pageLayout.turn(currentPage, actualImageList.size, forward)
                val segment = if (target in actualImageList.indices) null else if (forward) nextSegment else previousSegment
                val images = segment?.images ?: actualImageList
                val index = if (segment == null) target else if (forward) 0 else images.lastIndex
                val spread = layoutFor(segment).pages(index, images.size)
                val width = if (spread.first == spread.last) viewport.width else (viewport.width + 1) / 2
                for (page in spread) put(images[page], width)
            }
        })
        LaunchedEffect(viewport, accountRevision) {
            val imageLoader = SingletonImageLoader.get(platformContext)
            val jobs = mutableMapOf<String, Job>()
            snapshotFlow { visible to neighbors }.collect { (current, adjacent) ->
                for (url in jobs.keys.toList()) {
                    if (url !in current && (current.isEmpty() || url !in adjacent)) jobs.remove(url)?.cancel()
                }
                if (current.isNotEmpty()) {
                    for ((url, width) in adjacent) {
                        if (url in current || MissingThreadImage.isReaderUri(url)) continue
                        jobs.getOrPut(url) {
                            this@LaunchedEffect.launch {
                                val cookie = authRepository.cookieStore.load().orEmpty()
                                val request = buildImageRequest(platformContext, url, cookie = cookie, enableCrossfade = false)
                                    .newBuilder().size(width, viewport.height).scale(coil3.size.Scale.FIT).build()
                                imageLoader.execute(request)
                            }
                        }
                    }
                }
            }
        }
    }

    fun requestNeighbor(forward: Boolean) {
        if (forward && (nextRequest == 0 || nextError != null)) nextRequest++
        if (!forward && (previousRequest == 0 || previousError != null)) previousRequest++
    }

    val latestLayout by rememberUpdatedState(pageLayout)
    if (isCatalogMode && actualImageList.isNotEmpty()) for (forward in listOf(false, true)) key(forward) {
        val step = if (forward) 1 else -1
        val withinThread = sourcePage + step in 1..sourcePageCount && !(if (forward) exhaustedAfter else exhaustedBefore)
        val known = if (withinThread) activeThread else if (forward) nextChapter else previousChapter
        val catalogPage = if (withinThread || known != null) currentTagPage else (if (forward) afterCatalog else beforeCatalog) ?: currentTagPage
        val available = if (forward) hasNextChapter else hasPrevChapter
        LaunchedEffect(activeTid, sourcePage, sourceAuthor, accountRevision, withinThread, known?.tid, known?.let { knownAuthors[it.tid] }, catalogPage, emptyChapters.size, available) {
            val owner = activeTid
            val ownerPage = sourcePage
            val ownerRevision = accountRevision
            val retained = if (forward) nextSegment else previousSegment
            // A promoted segment already knows the actual image on its return path, even across text-only pages.
            if (available && retained != null && withinThread && retained.tid != owner) {
                if (forward) exhaustedAfter = true else exhaustedBefore = true
                return@LaunchedEffect
            }
            if (available && retained != null && retained.catalogPage == catalogPage &&
                (known == null || known.tid == retained.tid) &&
                (!withinThread || (retained.page - ownerPage) * step > 0)) return@LaunchedEffect
            if (forward) { nextSegment = null; nextError = null }
            else { previousSegment = null; previousError = null }
            if (!available) return@LaunchedEffect
            var lastAttempt = -1
            snapshotFlow {
                val demand = if (forward) nextRequest else previousRequest
                val visible = latestLayout.pages(currentPage, actualImageList.size)
                val near = if (forward) visible.last >= actualImageList.lastIndex - 1 else visible.first <= 1
                (demand > 0 || separatorForward == forward || near && visible.any { displayedImage == actualImageList[it] }) to demand
            }.collect { (needed, demand) ->
                if (!needed || lastAttempt == demand || (if (forward) nextSegment else previousSegment) != null) return@collect
                lastAttempt = demand
                if (forward) nextError = null else previousError = null
                try {
                    val chapters = if (catalogPage == currentTagPage) currentThreads else
                        loadedThreadsByPage[catalogPage] ?: loadCatalogPage(catalogPage, preferCache = true)
                        ?: error(i18n("無法載入閱讀目錄"))
                    // Refreshed catalog pages can overlap the page the reader just left.
                    val chapter = known ?: (if (forward) chapters else chapters.asReversed()).firstOrNull { candidate ->
                        candidate.tid !in emptyChapters && candidate.tid !in catalogIds
                    }
                        ?: return@collect // An overlapping/empty catalog page will advance the candidate on recomposition.
                    val segment = loadMangaSegment(chapter, catalogPage, chapters, author = knownAuthors[chapter.tid],
                        firstPage = if (withinThread) ownerPage + step else 1,
                        fromEnd = !withinThread && !forward, forward = forward, newThread = !withinThread,
                        sourceAuthor = if (withinThread) sourceAuthor else knownAuthors[chapter.tid].takeIf { smartMode },
                        tagId = tagId, subscriptionId = rssSubscriptionId, offline = offlineOnly,
                        downloads = downloadRepository, threads = threadRepository, errorMessage = { errorMessages.resolve(it) },
                        awaitFurtherPages = {
                            // A long discussion may contain many replies without a manga image.
                            snapshotFlow { if (forward) nextRequest else previousRequest }.first { it > 0 }
                        })
                    if (activeTid == owner && sourcePage == ownerPage && UserStore.accountRevisions.value == ownerRevision) {
                        if (segment == null && withinThread) {
                            if (forward) exhaustedAfter = true else exhaustedBefore = true
                        } else if (segment == null) {
                            // Further cross-thread probes require a deliberate turn at the boundary.
                            snapshotFlow { if (forward) nextRequest else previousRequest }.first { it > 0 }
                            emptyChapters = emptyChapters + chapter.tid
                        } else if (forward) nextSegment = segment else previousSegment = segment
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    // A swipe joining an in-flight preload is still the same attempt.
                    lastAttempt = if (forward) nextRequest else previousRequest
                    val message = error.message ?: i18n("圖片載入失敗")
                    if (forward) nextError = message else previousError = message
                }
            }
        }
    }

    fun commitNeighbor(forward: Boolean, imageIndex: Int): Boolean {
        val incoming = (if (forward) nextSegment else previousSegment) ?: return false
        if (imageIndex !in incoming.images.indices) return false
        val incomingFirst = scrollListState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull {
            localStripIndex(it.key, incoming.tid, incoming.page)
        }
        stripHead = headFor(incomingFirst ?: imageIndex)
        separatorForward = null
        currentHistorySaver()
        val outgoing = MangaSegment(activeTid, sourcePage, sourcePageCount, sourceAuthor,
            actualImageList, imageFloors, actualPostId, currentTagPage, currentThreads, isDownloadedTagChapter)
        previousSegment = if (forward) outgoing else null
        nextSegment = if (forward) null else outgoing
        previousError = null
        nextError = null
        previousRequest = 0
        nextRequest = 0
        pendingScrollRestore = null
        passiveImageIndex = null
        restoreHistoryForActiveThread = false
        startFromLastPage = false
        skipTextAnchor = false
        if (currentTagPage != incoming.catalogPage) currentThreads = incoming.chapters
        currentTagPage = incoming.catalogPage
        adopted = incoming
        activeTid = incoming.tid
        sourceAuthor = incoming.author
        sourcePage = incoming.page
        sourcePageCount = incoming.pageCount
        actualImageList = incoming.images
        actualPostId = incoming.postId
        imageFloors = incoming.floors
        isDownloadedTagChapter = incoming.downloadedChapter
        isLoadingImages = false
        currentPage = imageIndex
        snapNextTransition = true
        return true
    }

    /** Reset zoom with animation */
    fun resetZoom(animated: Boolean = false) {
        scope.launch {
            if (animated) {
                launch { scaleAnim.animateTo(1f, tween(250)) }
                launch { offsetXAnim.animateTo(0f, tween(250)) }
                launch { offsetYAnim.animateTo(0f, tween(250)) }
            } else {
                scaleAnim.snapTo(1f)
                offsetXAnim.snapTo(0f)
                offsetYAnim.snapTo(0f)
            }
        }
    }
    
    LaunchedEffect(firstPageAlone) {
        if (readingMode.isDoublePage) resetZoom()
    }

    fun prepareChapterSwitch(
        forward: Boolean,
        startAtLastPage: Boolean = false,
        startPageIndex: Int? = null,
        resumeTarget: Boolean = false,
    ) {
        currentHistorySaver()
        adopted = null
        stripHead = 0
        separatorForward = null
        previousSegment = null
        nextSegment = null
        previousError = null
        nextError = null
        previousRequest = 0
        nextRequest = 0
        pendingScrollRestore = null
        passiveImageIndex = null
        skipTextAnchor = false
        cancelPageDrag()
        snapNextTransition = false
        userScrollingStrip = false
        restoreHistoryForActiveThread = resumeTarget
        startFromLastPage = startAtLastPage
        pageTurnDirection = if (forward) 1 else -1
        pageTransitionSerial++
        currentPage = startPageIndex?.coerceAtLeast(0) ?: 0
        actualImageList = emptyList()
        actualPostId = null
        resetZoom()
    }

    var stripTurnDestination by remember { mutableStateOf<Triple<ThreadId, Int, Int>?>(null) }
    var pendingPageTurn by remember(activeTid, sourcePage, readingMode, currentPage) { mutableStateOf<Boolean?>(null) }

    fun neighborImageIndex(forward: Boolean): Int? {
        val segment = (if (forward) nextSegment else previousSegment) ?: return null
        return if (segment.images.isEmpty()) null else if (forward) 0 else segment.images.lastIndex
    }

    fun isSeparatorPage(page: Int) = page == -1 && hasSeparator(false) || page == actualImageList.size && hasSeparator(true)
    fun canPreviewPage(page: Int): Boolean {
        if (page in actualImageList.indices || isSeparatorPage(page)) return true
        val forward = page >= actualImageList.size
        val edge = if (forward) actualImageList.size else -1
        val neighborPage = if (hasSeparator(forward)) edge + (if (forward) 1 else -1) else edge
        return page == neighborPage && neighborImageIndex(forward) != null
    }
    fun commitPreviewPage(page: Int): Boolean {
        if (isSeparatorPage(page)) {
            separatorForward = page >= actualImageList.size
            return true
        }
        if (page in actualImageList.indices) {
            separatorForward = null
            currentPage = page
            return true
        }
        val forward = page >= actualImageList.size
        val index = neighborImageIndex(forward) ?: return false
        return commitNeighbor(forward, index)
    }

    @Composable
    fun ChapterCard(forward: Boolean) {
        val neighbor = if (forward) nextSegment else previousSegment
        val title = neighbor?.let { part -> part.chapters.firstOrNull { it.tid == part.tid }?.title }
        InterstitialCard(
            prevTitle = if (forward) activeTitle else title, nextTitle = if (forward) title else activeTitle,
            isPrev = !forward, isEnd = neighbor == null, readingMode = readingMode,
        )
    }

    fun waitForNeighbor(forward: Boolean) {
        val hasNeighbor = if (forward) hasNextChapter else hasPrevChapter
        if ((!hasNeighbor && !awaitingCatalog) || actualImageList.isEmpty()) return
        pendingPageTurn = forward
        if (isScrollMode && neighborImageIndex(forward) == null) {
            scrollListState.requestScrollToItem(if (forward) stripIndex(actualImageList.size) else 0)
        }
        if ((if (forward) nextError else previousError) == null) requestNeighbor(forward)
    }

    LaunchedEffect(pendingPageTurn, previousSegment, nextSegment, hasPrevChapter, hasNextChapter, awaitingCatalog, showOverlay, showCatalog, showSettings) {
        val forward = pendingPageTurn ?: return@LaunchedEffect
        if (showOverlay || showCatalog || showSettings || !awaitingCatalog && !(if (forward) hasNextChapter else hasPrevChapter) && !hasSeparator(forward)) {
            pendingPageTurn = null
            return@LaunchedEffect
        }
        if (!isScrollMode && hasSeparator(forward) && separatorForward == null) {
            separatorForward = forward
            pendingPageTurn = null
            return@LaunchedEffect
        }
        val index = neighborImageIndex(forward) ?: return@LaunchedEffect
        if (commitNeighbor(forward, index)) {
            if (isScrollMode) stripTurnDestination = Triple(activeTid, sourcePage, index)
            pendingPageTurn = null
            snapNextTransition = true
            resetZoom()
        }
    }

    LaunchedEffect(stripTurnDestination, activeTid, sourcePage) {
        val (tid, page, index) = stripTurnDestination ?: return@LaunchedEffect
        if (tid == activeTid && page == sourcePage) restoreStripImage(index)
        stripTurnDestination = null
    }

    fun setReaderPage(page: Int) {
        separatorForward = null
        pendingPageTurn = null
        pendingScrollRestore = null
        cancelPageDrag()
        snapNextTransition = false
        pageTurnDirection = 0
        currentPage = page
    }

    fun pagePreviewSide(targetPage: Int): Int {
        val targetIsNext = targetPage > pagerPosition()
        return if (isVerticalMode) {
            if (targetIsNext) 1 else -1
        } else if (isRtl) {
            if (targetIsNext) -1 else 1
        } else {
            if (targetIsNext) 1 else -1
        }
    }

    fun settlePageDrag(targetPage: Int?, shouldCommit: Boolean) {
        val axisSize = if (isVerticalMode) containerSize.height else containerSize.width
        if (axisSize <= 0 || targetPage == null || !canPreviewPage(targetPage)) {
            cancelPageDrag()
            return
        }

        isPageDragSettling = true
        settlingCommitTarget = targetPage.takeIf { shouldCommit }
        pageAnimationOwner.launch(scope, onFinished = ::clearPageDrag) {
            val animation = Animatable(pageDragOffset)
            if (shouldCommit) {
                val side = pagePreviewSide(targetPage)
                animation.animateTo(-side * axisSize.toFloat(), tween(180)) {
                    pageDragOffset = value
                }
                snapNextTransition = true
                // Commit without cancelling our own frame handoff.
                pageTurnDirection = 0
                readyBaseImages = emptySet()
                if (!commitPreviewPage(targetPage)) return@launch
                committedPageOverlay = pagerPosition()
                pageDragTarget = pagerPosition()
                settlingCommitTarget = null
                resetZoom()
                // Hand off both images together when both previews were already visible.
                val destination = layoutFor().pages(pagerPosition(), actualImageList.size)
                    .map { actualImageList[it] }
                    .filter { it in readyPreviewImages && !MissingThreadImage.isReaderUri(it) }
                if (destination.isNotEmpty()) {
                    snapshotFlow { readyBaseImages }.first { it.containsAll(destination) }
                }
                withFrameNanos { }
            } else {
                animation.animateTo(0f, tween(180)) {
                    pageDragOffset = value
                }
            }
        }
    }

    /** Handle back press: settings > overlay > touchZonePreview */
    fun handleBack(): Boolean {
        return when {
            showCatalog -> { showCatalog = false; true }
            showSettings -> { showSettings = false; true }
            showOverlay -> { showOverlay = false; true }
            showTouchZonePreview -> { showTouchZonePreview = false; true }
            else -> false
        }
    }

    /** Register back handler */
    DisposableEffect(Unit) {
        val handler = { handleBack() }
        navigator.backHandlers.add(handler)
        onDispose { navigator.backHandlers.remove(handler) }
    }

    /** Handle single tap touch zone logic */
    fun handleSingleTap(xFraction: Float, yFraction: Float) {
        if (showCatalog) { showCatalog = false; return }
        if (showSettings) { showSettings = false; return }
        if (showOverlay) return  // Overlay dismissed via its own scrim
        if (showTouchZonePreview) { showTouchZonePreview = false; return }

        if (touchZoneLayout != TouchZoneLayout.DISABLED) {
            val action = getEffectiveMangaTouchAction(
                layout = touchZoneLayout,
                xFraction = xFraction,
                yFraction = yFraction,
                reverseTouchZones = reverseTouchZones,
                isRtl = isRtl,
            )
            when (action) {
                TouchAction.PREV, TouchAction.NEXT -> {
                    if (actualImageList.isEmpty()) return
                    val forward = action == TouchAction.NEXT
                    val target = turnTarget(forward)
                    if (isScrollMode) {
                        if (target !in actualImageList.indices) waitForNeighbor(forward)
                    } else if (target in actualImageList.indices) {
                        setReaderPage(target)
                        resetZoom()
                    } else if (canPreviewPage(target)) {
                        cancelPageDrag()
                        pageDragTarget = target
                        settlePageDrag(target, shouldCommit = true)
                    } else {
                        waitForNeighbor(forward)
                    }
                }
                TouchAction.MENU -> showOverlay = true
                null -> {}
            }
        } else {
            showOverlay = !showOverlay
        }
    }

    // Local function references compare equal even when they capture a different active page.
    val latestSingleTap by rememberUpdatedState { x: Float, y: Float -> handleSingleTap(x, y) }
    val latestTurnTarget by rememberUpdatedState { forward: Boolean -> turnTarget(forward) }
    val takeOverPageTurn by rememberUpdatedState {
        val target = settlingCommitTarget
        if (committedPageOverlay != null) {
            clearPageDrag()
        } else if (target != null) {
            val previousPage = pagerPosition()
            val previousTid = activeTid
            val previousSource = sourcePage
            val side = pagePreviewSide(target)
            val axis = if (isVerticalMode) containerSize.height else containerSize.width
            if (commitPreviewPage(target)) {
                pageDragOffset = rebaseImagePageDragOffset(pageDragOffset, side, axis)
                pageDragTarget = if (activeTid == previousTid && sourcePage == previousSource) previousPage
                    else if (target > previousPage) -1 else actualImageList.size
                settlingCommitTarget = null
                snapNextTransition = true
            } else clearPageDrag()
        }
    }
    val latestCanPreview by rememberUpdatedState { page: Int -> canPreviewPage(page) }
    val clearPendingPageTurn by rememberUpdatedState { pendingPageTurn = null }
    val latestSettleDrag by rememberUpdatedState { page: Int?, commit: Boolean -> settlePageDrag(page, commit) }
    val latestWaitForNeighbor by rememberUpdatedState { forward: Boolean -> waitForNeighbor(forward) }

    /** Handle double tap → animated zoom toggle */
    fun handleDoubleTap(tapOffset: Offset) {
        scope.launch {
            if (scaleAnim.value > 1.1f) {
                // Zoom Out
                launch { scaleAnim.animateTo(1f, tween(280)) }
                launch { offsetXAnim.animateTo(0f, tween(280)) }
                launch { offsetYAnim.animateTo(0f, tween(280)) }
            } else {
                // Zoom In
                val centerX = containerSize.width / 2f
                val centerY = containerSize.height / 2f
                val targetScale = 2.0f
                offsetXAnim.updateBounds(-centerX, centerX)
                offsetYAnim.updateBounds(-centerY, centerY)
                launch { scaleAnim.animateTo(targetScale, tween(280)) }
                launch { offsetXAnim.animateTo((centerX - tapOffset.x) * (targetScale - 1f), tween(280)) }
                launch { offsetYAnim.animateTo((centerY - tapOffset.y) * (targetScale - 1f), tween(280)) }
            }
        }
    }

    val handleStripDrag by rememberUpdatedState { forward: Boolean ->
        pendingScrollRestore = null
        clearPendingPageTurn()
        if (!restoreHistoryForActiveThread) {
            stripForward = forward
            userScrollingStrip = true
            passiveImageIndex = null
            if (forward && !scrollListState.canScrollForward && nextSegment == null && nextError == null) requestNeighbor(true)
            if (!forward && !scrollListState.canScrollBackward) {
                if (stripHead > 0) stripHead = (stripHead - STRIP_PREFIX_CHUNK).coerceAtLeast(0)
                else if (previousSegment == null && previousError == null) requestNeighbor(false)
            }
        }
    }
    val stripScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y != 0f) handleStripDrag(available.y < 0)
                return Offset.Zero
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Zoomable Content Box
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (isScrollMode) Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .clipToBounds()
                    else Modifier
                )
                .onSizeChanged {
                    if (containerSize != it) {
                        cancelPageDrag()
                        if (readingMode.isDoublePage && containerSize != IntSize.Zero) resetZoom()
                    }
                    containerSize = it
                }
                // 1. Unified Tap Handler
                .pointerInput(touchZoneLayout, reverseTouchZones, pageLayout, showSeparators, activeTid, sourcePage, accountRevision) {
                    detectTapGestures(
                        onTap = { offset ->
                            val xFrac = offset.x / size.width.toFloat()
                            val yFrac = offset.y / size.height.toFloat()
                            latestSingleTap(xFrac, yFrac)
                        },
                        onDoubleTap = { handleDoubleTap(it) },
                        onLongPress = { offset ->
                            if (separatorForward == null) {
                                // The spread pivots about its center. Only pan shifts the spine on screen.
                                val rightSide = offset.x >= size.width / 2f + offsetXAnim.value
                                val index = pageLayout.imageAt(currentPage, actualImageList.size, rightSide)
                                actualImageList.getOrNull(index)?.let {
                                    contextMenuImageUrl = it
                                    showContextMenu = true
                                }
                            }
                        }
                    )
                }
                // 2. Swipe handler for paged modes
                .pointerInput(pageLayout, accountRevision) {
                    if (!isScrollMode) {
                        var dragAccX = 0f
                        var dragAccY = 0f
                        var gestureDragX = 0f
                        var gestureDragY = 0f
                        var swipeVelocityTracker = VelocityTracker()
                        detectDragGestures(
                            onDragStart = {
                                clearPendingPageTurn()
                                pageAnimationOwner.cancel()
                                // A second swipe starts on the destination of a released, committed turn.
                                // This also applies when the destination belongs to a neighboring thread.
                                takeOverPageTurn()
                                dragAccX = if (isVerticalMode) 0f else pageDragOffset
                                dragAccY = if (isVerticalMode) pageDragOffset else 0f
                                gestureDragX = 0f
                                gestureDragY = 0f
                                swipeVelocityTracker = VelocityTracker()
                                isPageDragSettling = false
                            },
                            onDragEnd = {
                                val preview = pageDragTarget
                                val axisSize = if (isVerticalMode) containerSize.height else containerSize.width
                                val velocity = swipeVelocityTracker.calculateVelocity()
                                val dir = if (!isVerticalMode && isRtl) -1 else 1
                                val drag = (if (isVerticalMode) gestureDragY else gestureDragX) * dir
                                val speed = (if (isVerticalMode) velocity.y else velocity.x) * dir
                                val movement = when {
                                    abs(speed) >= 1200f -> speed
                                    axisSize > 0 && abs(drag) >= axisSize * 0.4f -> drag
                                    else -> 0f
                                }
                                val forward = movement < 0f
                                val target = latestTurnTarget(forward)
                                val turn = movement != 0f && scaleAnim.value <= 1.05f
                                if (turn && latestCanPreview(target)) {
                                    if (preview != target) pageDragOffset = 0f
                                    pageDragTarget = target
                                    latestSettleDrag(target, true)
                                } else {
                                    if (turn) latestWaitForNeighbor(forward)
                                    latestSettleDrag(preview, false)
                                }
                            },
                            onDragCancel = {
                                latestSettleDrag(pageDragTarget, false)
                            }
                        ) { change, dragAmount ->
                            if (scaleAnim.value <= 1.05f && !isPageDragSettling) {
                                swipeVelocityTracker.addPosition(change.uptimeMillis, change.position)
                                dragAccX += dragAmount.x
                                dragAccY += dragAmount.y
                                gestureDragX += dragAmount.x
                                gestureDragY += dragAmount.y
                                val effectiveDrag = if (isVerticalMode) dragAccY else dragAccX * if (isRtl) -1 else 1
                                val target = when {
                                    effectiveDrag == 0f -> null
                                    else -> latestTurnTarget(effectiveDrag < 0f)
                                }?.takeIf(latestCanPreview)
                                pageDragTarget = target
                                pageDragOffset = if (target != null) {
                                    val rawOffset = if (isVerticalMode) dragAccY else dragAccX
                                    val axisSize = if (isVerticalMode) containerSize.height else containerSize.width
                                    if (axisSize > 0) {
                                        rawOffset.coerceIn(-axisSize.toFloat(), axisSize.toFloat())
                                    } else {
                                        rawOffset
                                    }
                                } else {
                                    0f
                                }
                                change.consume() // Prevent other gestures from seeing this unzoomed drag
                            }
                        }
                    }
                }
                // 3. Zoom and Pan Handler
                .pointerInput(readingMode) {
                    awaitEachGesture {
                        var pan: Offset
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var currentScale = scaleAnim.value
                        var currentOffsetX = offsetXAnim.value
                        var currentOffsetY = offsetYAnim.value
                        
                        var boundX: Float
                        var boundY: Float
                        var lastMoveTime = down.uptimeMillis
                        var isStaleFling = false
                        var isPanning = false

                        val velocityTracker = VelocityTracker()
                        velocityTracker.addPosition(down.uptimeMillis, down.position)

                        do {
                            val event = awaitPointerEvent()
                            if (event.changes.size == 1) {
                                val change = event.changes[0]
                                if (change.pressed) {
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    if ((change.position - change.previousPosition).getDistance() > 1f) {
                                        lastMoveTime = change.uptimeMillis
                                    }
                                } else {
                                    if (change.uptimeMillis - lastMoveTime > 60L) {
                                        isStaleFling = true
                                    }
                                }
                            } else {
                                velocityTracker.resetTracking()
                                isStaleFling = true // Never fling after a multitouch/pinch release
                            }

                            if (event.changes.size >= 2) {
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                
                                if (zoomChange != 1f || panChange != Offset.Zero) {
                                    val newScale = (currentScale * zoomChange).coerceIn(1f, 5f)
                                    val effectiveZoom = newScale / currentScale
                                    currentScale = newScale
                                    
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val centerX = containerSize.width / 2f
                                    val centerY = containerSize.height / 2f
                                    val locCentroidX = centroid.x - centerX
                                    val locCentroidY = centroid.y - centerY
                                    
                                    currentOffsetX = locCentroidX - (locCentroidX - currentOffsetX) * effectiveZoom + panChange.x
                                    currentOffsetY = locCentroidY - (locCentroidY - currentOffsetY) * effectiveZoom + panChange.y
                                    
                                    boundX = if (currentScale > 1f) (containerSize.width * (currentScale - 1f)) / 2f else 0f
                                    boundY = if (currentScale > 1f) (containerSize.height * (currentScale - 1f)) / 2f else 0f
                                    offsetXAnim.updateBounds(-boundX, boundX)
                                    offsetYAnim.updateBounds(-boundY, boundY)
                                    
                                    currentOffsetX = currentOffsetX.coerceIn(-boundX, boundX)
                                    currentOffsetY = currentOffsetY.coerceIn(-boundY, boundY)
                                    
                                    scope.launch { 
                                        scaleAnim.snapTo(currentScale) 
                                        offsetXAnim.snapTo(currentOffsetX)
                                        offsetYAnim.snapTo(currentOffsetY)
                                    }
                                }
                                event.changes.forEach { it.consume() } // consume pinch
                            } else if (currentScale > 1.1f && event.changes.size == 1) {
                                val change = event.changes[0]
                                pan = change.position - change.previousPosition
                                
                                boundX = if (currentScale > 1f) (containerSize.width * (currentScale - 1f)) / 2f else 0f
                                boundY = if (currentScale > 1f) (containerSize.height * (currentScale - 1f)) / 2f else 0f
                                offsetXAnim.updateBounds(-boundX, boundX)
                                offsetYAnim.updateBounds(-boundY, boundY)
                                
                                if (!isPanning && (change.position - down.position).getDistance() > 18f) {
                                    isPanning = true
                                }
                                
                                if (isPanning) {
                                    currentOffsetX = (currentOffsetX + pan.x).coerceIn(-boundX, boundX)
                                    if (!isScrollMode) {
                                        currentOffsetY = (currentOffsetY + pan.y).coerceIn(-boundY, boundY)
                                        change.consume() // Consume 1-finger drag so background lists don't scroll
                                    }
                                    scope.launch {
                                        offsetXAnim.snapTo(currentOffsetX)
                                        if (!isScrollMode) offsetYAnim.snapTo(currentOffsetY)
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })

                        // ── Inertia / Fling Animation ──
                        if (currentScale > 1.1f && !isStaleFling) {
                            val velocity = velocityTracker.calculateVelocity()
                            if (abs(velocity.x) > 300f || (!isScrollMode && abs(velocity.y) > 300f)) {
                                scope.launch {
                                    if (abs(velocity.x) > 300f) {
                                        launch {
                                            offsetXAnim.animateDecay(
                                                initialVelocity = velocity.x * 0.4f,
                                                animationSpec = exponentialDecay()
                                            )
                                        }
                                    }
                                    if (!isScrollMode && abs(velocity.y) > 300f) {
                                        launch {
                                            offsetYAnim.animateDecay(
                                                initialVelocity = velocity.y * 0.4f,
                                                animationSpec = exponentialDecay()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .graphicsLayer {
                    scaleX = scaleAnim.value
                    scaleY = scaleAnim.value
                    translationX = offsetXAnim.value
                    translationY = offsetYAnim.value
                }
        ) {
            if (isScrollMode) {
                val prev = previousSegment
                val next = nextSegment
                val beforeKey = "previous:${activeTid.value}:$sourcePage"
                val afterKey = next?.let { "previous:${it.tid.value}:${it.page}" } ?: "next:${activeTid.value}:$sourcePage"
                // A preceding scan re-enters composition on every backward drag. Reserve its
                // measured height while Coil restores the painter so the gesture keeps its distance.
                val scanHeights = remember(containerSize.width, accountRevision) { linkedMapOf<String, Int>() }
                fun LazyListScope.segmentImages(tid: ThreadId, page: Int, urls: List<String>, first: Int, hasFollowing: Boolean) {
                    val prefix = stripKeyPrefix(tid, page)
                    val active = tid == activeTid && page == sourcePage
                    items((urls.size - first).coerceAtLeast(0), key = { offset -> "$prefix${first + offset}" }) { offset ->
                        val index = first + offset
                        val url = urls[index]
                        val target = pendingScrollRestore?.takeIf { active && it.first == index }
                        var renderedHeight by remember(url) { mutableIntStateOf(0) }
                        if (active && index == currentPage && renderedHeight > 0) {
                            SideEffect { displayedImage = url }
                        }
                        if (target != null && renderedHeight != 0) {
                            LaunchedEffect(target, renderedHeight, prev, previousError, hasPrevChapter) {
                                if (pendingScrollRestore == target) {
                                    if (target.second < 0 && hasPrevChapter && prev == null && previousError == null) {
                                        requestNeighbor(false)
                                        return@LaunchedEffect
                                    }
                                    if (renderedHeight > 0) {
                                        scrollListState.requestScrollToItem(stripIndex(index), target.second.coerceAtMost(renderedHeight - 1))
                                    }
                                    pendingScrollRestore = null
                                }
                            }
                        }
                        ImageViewer(
                            url = url,
                            imageZoom = imageZoom.takeIf { inspectImage && active && index == currentPage },
                            contentDescription = i18n("第{}頁", index + 1),
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier.fillMaxWidth(),
                            cachedHeightPx = scanHeights[url] ?: scanHeights[actualImageList.getOrNull(currentPage)]
                                ?: containerSize.height.takeIf { it > 0 },
                            reuseCachedPainterWhileLoading = true,
                            enableContextMenu = false,
                            isDarkTheme = true,
                            imageVerticalPadding = 0.dp,
                            onRenderedHeightChanged = { height ->
                                renderedHeight = height
                                if (scanHeights.size >= STRIP_HEIGHT_CACHE_LIMIT && url !in scanHeights) {
                                    scanHeights.remove(scanHeights.keys.first())
                                }
                                scanHeights[url] = height
                            },
                            onError = { _, _ -> renderedHeight = -1 },
                            enableCrossfade = false,
                        )
                        if (readingMode == ReadingMode.SCROLL_GAP && (index < urls.lastIndex || hasFollowing)) {
                            Spacer(Modifier.height(16.dp))
                        }
                    }
                }
                LazyColumn(
                    state = scrollListState,
                    modifier = Modifier.fillMaxSize().nestedScroll(stripScrollConnection),
                    verticalArrangement = Arrangement.Top,
                ) {
                    if (actualImageList.isEmpty()) {
                        item {
                            Box(modifier = Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                                if (isLoadingImages) {
                                    CircularProgressIndicator(color = YamiboTheme.colors.brownPrimary)
                                } else {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(
                                            imageVector = YamiboIcons.Book,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.5f),
                                            modifier = Modifier.size(48.dp)
                                        )
                                        Spacer(Modifier.height(16.dp))
                                        Text(
                                            text = imageLoadError ?: if (offlineOnly) i18n("此話尚無可離線閱讀的圖片") else i18n("沒有找到圖片"),
                                            color = Color.White.copy(alpha = 0.5f),
                                            fontSize = 14.sp,
                                        )
                                        Spacer(Modifier.height(16.dp))
                                        OutlinedButton(
                                            onClick = { retryTrigger++ },
                                            colors = outlinedButtonColors(contentColor = Color.White.copy(alpha = 0.8f))
                                        ) {
                                            Text(i18n("重新載入"))
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (stripHead == 0 && prev != null) {
                            segmentImages(prev.tid, prev.page, prev.images, (prev.images.size - STRIP_PREFIX_CHUNK).coerceAtLeast(0), hasFollowing = true)
                        }
                        if (stripHead == 0 && isCatalogMode && hasLeadingStripItem()) item(key = beforeKey) {
                            if (hasSeparator(false)) Box(Modifier.fillParentMaxSize()) { ChapterCard(false) }
                            else StripNeighborStatus(previousError, { requestNeighbor(false) }, { showCatalog = true })
                        }
                        segmentImages(activeTid, sourcePage, actualImageList, stripHead, hasFollowing = next != null)
                        if (hasSeparator(true)) item(key = afterKey) { Box(Modifier.fillParentMaxSize()) { ChapterCard(true) } }
                        else if (next == null && (hasNextChapter || awaitingCatalog)) item(key = afterKey) {
                            StripNeighborStatus(nextError, { requestNeighbor(true) }, { showCatalog = true })
                        }
                        if (next != null) segmentImages(next.tid, next.page, next.images, 0, hasFollowing = false)
                    }
                }

                LaunchedEffect(activeTid, sourcePage, readingMode, prev, next, hasPrevChapter, hasNextChapter) {
                    snapshotFlow {
                        val layout = scrollListState.layoutInfo
                        val visible = layout.visibleItemsInfo
                        val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
                        val first = visible.firstOrNull()
                        val last = visible.lastOrNull()
                        val selected = when {
                            !isCatalogMode -> first
                            !stripForward && !scrollListState.canScrollBackward -> first
                            stripForward && !scrollListState.canScrollForward -> last
                            else -> visible.lastOrNull { it.offset <= center } ?: first
                        }
                        Triple(selected?.key, first?.key to last?.key, userScrollingStrip to scrollListState.isScrollInProgress)
                    }.collect { (selected, edges, motion) ->
                        if (motion.first && !restoreHistoryForActiveThread) {
                            val previousIndex = prev?.let { localStripIndex(selected, it.tid, it.page) }
                            val nextIndex = next?.let { localStripIndex(selected, it.tid, it.page) }
                            val promoted = when {
                                !stripForward && previousIndex != null -> commitNeighbor(false, previousIndex)
                                stripForward && nextIndex != null -> commitNeighbor(true, nextIndex)
                                else -> false
                            }
                            if (promoted) {
                                if (!motion.second) userScrollingStrip = false
                                return@collect
                            }
                            val localPage = when (selected) {
                                beforeKey -> 0
                                afterKey -> actualImageList.lastIndex
                                else -> localStripIndex(selected, activeTid, sourcePage)
                            }
                            if (localPage != null && localPage in actualImageList.indices) currentPage = localPage
                            localStripIndex(edges.first, activeTid, sourcePage)?.let { stripHead = headFor(it) }
                            if (edges.first == beforeKey && prev == null && previousError == null) requestNeighbor(false)
                            if (edges.second == afterKey && next == null && nextError == null) requestNeighbor(true)
                            if (!motion.second) {
                                userScrollingStrip = false
                                currentHistorySaver()
                            }
                        }
                    }
                }
            } else {
                @Composable
                fun PagedContent(
                    page: Int,
                    modifier: Modifier = Modifier,
                    showLoadingPlaceholder: Boolean = true,
                    isBase: Boolean = false,
                ) {
                    Box(modifier = modifier) {
                        if (actualImageList.isEmpty()) {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                if (isLoadingImages) {
                                    CircularProgressIndicator(color = YamiboTheme.colors.brownPrimary)
                                } else {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Icon(
                                            imageVector = YamiboIcons.Book,
                                            contentDescription = null,
                                            tint = Color.White.copy(alpha = 0.5f),
                                            modifier = Modifier.size(48.dp)
                                        )
                                        Spacer(Modifier.height(16.dp))
                                        Text(
                                            text = imageLoadError ?: if (offlineOnly) i18n("此話尚無可離線閱讀的圖片") else i18n("沒有找到圖片"),
                                            color = Color.White.copy(alpha = 0.5f),
                                            fontSize = 14.sp,
                                        )
                                        Spacer(Modifier.height(16.dp))
                                        OutlinedButton(
                                            onClick = { retryTrigger++ },
                                            colors = outlinedButtonColors(contentColor = Color.White.copy(alpha = 0.8f))
                                        ) {
                                            Text(i18n("重新載入"))
                                        }
                                    }
                                }
                            }
                        } else {
                            if (isSeparatorPage(page)) {
                                ChapterCard(page >= actualImageList.size)
                                return@Box
                            }
                            val segment = when {
                                page < 0 -> previousSegment
                                page >= actualImageList.size -> nextSegment
                                else -> null
                            }
                            val index = if (segment == null) page else if (page < 0) segment.images.lastIndex else 0
                            val images = segment?.images ?: actualImageList
                            val layout = layoutFor(segment)
                            val pages = layout.pages(index, images.size)
                            if (pages.isEmpty()) return@Box
                            key(segment?.tid ?: activeTid, segment?.page ?: sourcePage, pages) {
                                MangaPageImages(
                                    images = images,
                                    pages = pages,
                                    isRtl = layout.mode.isRtl,
                                    imageZoom = imageZoom.takeIf { inspectImage && isBase && page == pagerPosition() },
                                    showLoadingPlaceholder = showLoadingPlaceholder,
                                    onSuccess = { imageUrl ->
                                        if (isBase && page == pagerPosition()) {
                                            if (isPageDragSettling) readyBaseImages += imageUrl
                                            displayedImage = imageUrl
                                        } else if (!isBase) readyPreviewImages.add(imageUrl)
                                    },
                                    onError = { imageUrl ->
                                        if (isPageDragSettling && isBase && page == pagerPosition()) readyBaseImages += imageUrl
                                    },
                                )
                            }
                        }
                    }
                }

                val presentedPage = pagerPosition()
                val dragTarget = pageDragTarget
                val activeDragTarget = dragTarget?.takeIf {
                    hasPageDragOffset &&
                        actualImageList.isNotEmpty() &&
                        canPreviewPage(it) &&
                        (it != presentedPage || committedPageOverlay == it) &&
                        containerSize != IntSize.Zero
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = ImageReaderPageTarget(
                            threadId = activeTid.value,
                            page = presentedPage,
                            layout = pageLayout,
                            transitionSerial = pageTransitionSerial,
                            directionOverride = pageTurnDirection,
                            snap = snapNextTransition,
                        ),
                        contentKey = { Triple(it.threadId, it.page, it.transitionSerial) },
                        transitionSpec = {
                            val forcedDir = targetState.directionOverride.takeIf { it != 0 }
                            val dir = forcedDir ?: if (targetState.page > initialState.page) 1 else -1

                            if (targetState.snap || targetState.layout != initialState.layout) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else if (isVerticalMode) {
                                slideInVertically(tween(300)) { it * dir } togetherWith
                                    slideOutVertically(tween(300)) { -it * dir }
                            } else {
                                val dirMul = if (isRtl) -1 else 1
                                slideInHorizontally(tween(300)) { it * dirMul * dir } togetherWith
                                    slideOutHorizontally(tween(300)) { -it * dirMul * dir }
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .zIndex(0f)
                            .graphicsLayer {
                                if (activeDragTarget != null) {
                                    if (isVerticalMode) {
                                        translationY = pageDragOffset
                                    } else {
                                        translationX = pageDragOffset
                                    }
                                }
                            }
                    ) { pageTarget ->
                        PagedContent(page = pageTarget.page, modifier = Modifier.fillMaxSize(),
                            isBase = pageTarget.threadId == activeTid.value)
                    }

                    if (activeDragTarget != null) {
                        PagedContent(
                            page = activeDragTarget,
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(if (committedPageOverlay == activeDragTarget) 2f else 1f)
                                .graphicsLayer {
                                    val offset = pageDragOffset
                                    val side = if (offset < 0f) 1 else -1
                                    if (isVerticalMode) {
                                        translationY = offset + side * containerSize.height
                                    } else {
                                        translationX = offset + side * containerSize.width
                                    }
                                },
                            showLoadingPlaceholder = activeDragTarget !in actualImageList.indices,
                        )
                    } else if (committedPageOverlay != null && committedPageOverlay == presentedPage) {
                        PagedContent(
                            page = presentedPage,
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(2f),
                            showLoadingPlaceholder = false,
                        )
                    }
                }
            }
        }

        StatusBarScrollToTop {
            if (actualImageList.isNotEmpty()) {
                setReaderPage(0)
                resetZoom()
                restoreStripImage(0)
            }
        }

        /** Overlays (Not affected by graphicsLayer zoom) */

        // Page Indicator
        val clampedPage = currentPage.coerceIn(0, actualImageList.lastIndex.coerceAtLeast(0))
        val pageLabel = pageLayout.pages(clampedPage, actualImageList.size).mangaPageLabel()
        if (!showOverlay && actualImageList.isNotEmpty()) {
            Text(
                text = "$pageLabel / ${actualImageList.size}",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 16.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            )
        }

        pendingPageTurn?.takeIf { !isScrollMode && !showOverlay }?.let { forward ->
            PagerNeighborStatus(
                forward = forward, failure = if (forward) nextError else previousError,
                retry = { requestNeighbor(forward) },
                openCatalog = { pendingPageTurn = null; showCatalog = true },
                cancel = { pendingPageTurn = null }, modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        // Touch zone preview overlay
        TouchZoneOverlay(
            visible = showTouchZonePreview,
            layout = touchZoneLayout,
            reverseTouchZones = reverseTouchZones,
            isRtl = isRtl,
        )

        // Manga overlay (TopBar + BottomBar) — has its own scrim for dismissal
        MangaReaderOverlay(
            visible = showOverlay && !showSettings && !showCatalog,
            title = activeTitle,
            currentPage = clampedPage,
            pageLabel = pageLabel,
            totalPages = actualImageList.size,
            isRtl = isRtl,
            onBack = {
                // Ignore back handlers by temporarily hiding overlays so pop() works normally
                showOverlay = false
                showSettings = false
                showTouchZonePreview = false
                showCatalog = false
                navigator.pop()
            },
            onPageChange = { page ->
                setReaderPage(page.coerceIn(0, actualImageList.lastIndex))
                restoreStripImage(currentPage)
                resetZoom()
            },
            onDownload = if (smartMode && !offlineOnly) { { downloadSelection = true } } else null,
            onSettings = { showSettings = true },
            onDismiss = { showOverlay = false },
            onCatalog = if (isCatalogMode) { { showCatalog = true; showOverlay = false } } else null,
            onNavigateToThread = if (isCatalogMode) { {
                currentHistorySaver()
                navigator.navigate(IThreadReaderScreen(
                    tid = activeTid,
                    title = activeTitle,
                    initialPage = sourcePage,
                    openingImage = lastImageSnapshot,
                    offlineOnly = offlineOnly,
                    offlinePage = if (offlineOnly) ThreadPageDownloadKey(activeTid.value, sourcePage, sourceAuthor?.value) else null,
                    fromModeSwitch = true,
                ))
                showOverlay = false
            } } else null,
            subtitle = catalogTitle,
            onShare = {
                val url = normalizeYamiboUrl("forum.php?mod=viewthread&tid=${activeTid.value}&mobile=2")
                shareText(platformContext, url, activeTitle)
            },
            onRefresh = if (isCatalogMode && isDownloadedTagChapter) { { showDownloadedRefreshConfirm = true } } else null,
        )

        if (downloadSelection && smartSeed != null && fid != null) {
            SmartComicDownloadDialog(
                chapters = currentThreads, authors = knownAuthors.toMap(), current = activeTid, complete = catalogVerified,
                onDismiss = { downloadSelection = false },
                onDownload = { selection ->
                    val owner = authRepository.currentUser()?.user?.uid ?: error(i18n("請先登入"))
                    smartCatalog.saveWork(owner, fid, smartSeed, currentThreads, catalogVerified)
                    selection.forEach { chapter ->
                        check(authRepository.currentUser()?.user?.uid == owner) { i18n("登入帳號已變更") }
                        val author = knownAuthors[chapter.tid] ?: run {
                            val result = threadRepository.fetchThread(chapter.tid, openerOnly = true)
                            if (result !is YamiboResult.Success) error(errorMessages.resolve(result))
                            val opener = result.value.thread.author
                            opener.uid.takeIf { it.value > 0 && opener.anonymous != true }
                        }
                        check(authRepository.currentUser()?.user?.uid == owner) { i18n("登入帳號已變更") }
                        if (author != null) knownAuthors[chapter.tid] = author
                        downloadRepository.enqueueThread(chapter.tid, chapter.title, author).getOrThrow()
                    }
                    feedbackController.post(i18n("已加入下載佇列"))
                }
            )
        }

        if (showDownloadedRefreshConfirm) {
            AlertDialog(
                onDismissRequest = { showDownloadedRefreshConfirm = false },
                title = { Text(i18n("重新整理下載內容"), color = YamiboTheme.colors.textStrong) },
                text = {
                    Text(
                        i18n("將從網站重新抓取此章圖片，成功後覆蓋本地下載；失敗會保留舊內容。"),
                        color = YamiboTheme.colors.textDark,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            showDownloadedRefreshConfirm = false
                            val key = activeCatalogDownloadKey()
                            if (key != null) {
                                scope.launch {
                                    isLoadingImages = true
                                    val result = when (key) {
                                        is TagMangaChapterDownloadKey -> downloadRepository.refreshTagMangaChapter(key)
                                        is RssMangaChapterDownloadKey -> downloadRepository.refreshRssMangaChapter(key)
                                        else -> YamiboResult.Failure("不支援的下載類型")
                                    }
                                    when (result) {
                                        is YamiboResult.Success -> {
                                            actualImageList = result.value.map { it.url }
                                            // The archive now carries the same floor and occurrence anchors as online reading.
                                            sourcePage = 1
                                            sourcePageCount = 1
                                            sourceAuthor = null
                                            imageFloors = result.value
                                            actualPostId = result.value.firstOrNull()?.pid
                                            previousSegment = null
                                            nextSegment = null
                                            isDownloadedTagChapter = true
                                            currentPage = currentPage.coerceIn(0, (actualImageList.size - 1).coerceAtLeast(0))
                                            feedbackController.post(i18n("已重新整理下載"))
                                        }
                                        else -> {
                                            feedbackController.post(i18n("重新整理下載失敗：{}", i18n(errorMessages.resolve(result))))
                                        }
                                    }
                                    isLoadingImages = false
                                }
                            }
                        },
                    ) {
                        Text(i18n("重新整理"), color = YamiboTheme.colors.brownPrimary)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showDownloadedRefreshConfirm = false }) {
                        Text(i18n("取消"), color = YamiboTheme.colors.textDark)
                    }
                },
                containerColor = YamiboTheme.colors.creamSurface,
            )
        }

        // Catalog Panel
        if (isCatalogMode) {
            AnimatedVisibility(
                visible = showCatalog,
                enter = EnterTransition.None,
                exit = ExitTransition.None,
            ) {
                val markOwner = if (smartMode) authRepository.currentUser()?.user?.uid else null
                TagCatalogPanel(
                    totalPages = currentTagTotalPages ?: 1,
                    smartDescending = smartDescending.takeIf { smartMode },
                    onReverse = { smartDescending = !smartDescending },
                    onRefresh = { smartRevision++ },
                    loading = smartLoading,
                    error = smartError,
                    loadedThreadsByPage = loadedThreadsByPage,
                    currentTagPage = currentTagPage,
                    currentThreadId = activeTid,
                    chapterStates = tagThreadChapterStates,
                    smartProgress = comicProgress,
                    onSetSmartChapterRead = if (markOwner == null || fid == null) null else { thread, read ->
                        val at = nextMangaObservation()
                        val markRevision = accountRevision
                        if (read) pendingUnread.remove(thread.tid) else pendingUnread[thread.tid] = at
                        chapterMarkTimes.value += thread.tid to at
                        if (!read && thread.tid == activeTid) {
                            suppressedChapterPosition = sourcePage to currentPage
                            lastImageSnapshot = null
                        }
                        appTaskManager.launch(
                            key = AppTaskKey("reader-mark:${thread.tid.value}"),
                            duplicatePolicy = AppTaskDuplicatePolicy.AllowParallel,
                            instanceId = at.toString(),
                        ) {
                            withMangaHistory {
                                if (authRepository.currentUser()?.user?.uid != markOwner || UserStore.accountRevisions.value != markRevision ||
                                    chapterMarkTimes.value[thread.tid] != at) return@withMangaHistory
                                val old = smartCatalog.chapterProgress(markOwner, fid, thread.tid)
                                if (old != null && old.observedAt > at) return@withMangaHistory
                                val cleared = !read && old != null && old.imageCount > 0L &&
                                    !smartCatalog.hasOtherChapterOwners(markOwner, fid, thread.tid) && run {
                                        val visit = historyRepo.getImagePositionAt(thread.tid, old.observedAt)?.lastVisitTime
                                            ?: smartCatalog.legacyImageVisit(markOwner, fid, thread.tid)
                                        visit != null && historyRepo.deleteImagePositionAt(thread.tid, visit) { _, delete ->
                                            smartCatalog.setRead(markOwner, fid, thread.tid, false, at, delete)
                                        }
                                    }
                                if (!cleared) smartCatalog.setRead(markOwner, fid, thread.tid, read, at)
                            }
                            withContext(Dispatchers.Main.immediate) {
                                if (pendingUnread[thread.tid] == at) pendingUnread.remove(thread.tid)
                                comicProgressRevision++
                            }
                        }
                    },
                    onPageOrThreadClick = { page, targetThread ->
                        if (targetThread == null) {
                            if (!loadedThreadsByPage.containsKey(page)) {
                                scope.launch {
                                    if (loadCatalogPage(page, preferCache = true) == null) {
                                        feedbackController.post(i18n("無法載入閱讀目錄"))
                                    }
                                }
                            }
                        } else {
                            showCatalog = false
                            // Navigate to target thread by updating local state
                            val targetState = tagThreadChapterStates[targetThread.tid.value.toLong()]
                            val markedUnread = smartMode && (pendingUnread.containsKey(targetThread.tid) ||
                                comicProgress[targetThread.tid.value.toLong()]?.let { it.imageCount == 0L && it.finished == 0L } == true)
                            if (targetThread.tid != activeTid || markedUnread && suppressedChapterPosition != null) {
                                val previousTagPage = currentTagPage
                                val previousThreadIndex = currentThreadIndex()
                                val pageThreads = loadedThreadsByPage[page] ?: currentThreads
                                val targetThreadIndex = pageThreads.indexOfFirst { it.tid == targetThread.tid }
                                val movingForward = when {
                                    page > previousTagPage -> true
                                    page < previousTagPage -> false
                                    targetThreadIndex >= 0 && previousThreadIndex >= 0 -> targetThreadIndex > previousThreadIndex
                                    else -> true
                                }
                                val targetStartPageIndex = targetState?.lastPageIndex
                                prepareChapterSwitch(
                                    forward = movingForward,
                                    startPageIndex = targetStartPageIndex,
                                    resumeTarget = isCatalogMode,
                                )
                                if (activeTid == targetThread.tid) {
                                    sourcePage = 1
                                    sourceAuthor = knownAuthors[targetThread.tid].takeIf { smartMode }
                                    retryTrigger++
                                }
                                activeTid = targetThread.tid
                                if (page != previousTagPage) {
                                    currentTagPage = page
                                    currentThreads = loadedThreadsByPage[page] ?: emptyList()
                                } else {
                                    currentTagPage = page
                                }
                            }
                        }
                    },
                    onDismiss = { showCatalog = false }
                )
            }
        }

        // Settings scrim to close panel when tapping outside
        if (showSettings) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(YamiboTheme.colors.brownDeep.copy(alpha = 0.18f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showSettings = false }
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .windowInsetsTopHeight(WindowInsets.statusBars)
                    .background(YamiboTheme.colors.brownDeep)
            )
        }

        // Settings panel
        MangaReaderSettingsPanel(
            visible = showSettings,
            currentReadingMode = readingMode,
            currentTouchZoneLayout = touchZoneLayout,
            readingModeSource = modeSource,
            threadModeOverrideEnabled = threadModeOverride != null,
            onReadingModeChange = { mode ->
                if (modeSource != EffectiveReadingModeSource.CatalogLongStrip) {
                    if (threadModeOverride != null) {
                        imageReaderModeOverrideRepository.setThreadMode(activeTid, activeAuthorId, mode)
                    } else {
                        mangaSettingsRepo.readingMode.setValue(mode)
                    }
                    resetZoom()
                }
            },
            onThreadModeOverrideEnabledChange = { enabled ->
                if (modeSource != EffectiveReadingModeSource.CatalogLongStrip) {
                    imageReaderModeOverrideRepository.setThreadMode(
                        activeTid,
                        activeAuthorId,
                        if (enabled) readingMode else null,
                    )
                    resetZoom()
                }
            },
            onTouchZoneLayoutChange = { layout -> mangaSettingsRepo.touchZone.setValue(layout); showTouchZonePreview = true },
            onReverseTouchZonesChanged = { showTouchZonePreview = true },
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        // Context menu (long press)
        ImageContextMenu(
            visible = showContextMenu,
            imageUrl = contextMenuImageUrl,
            onSetAsCover = if (tagId != null || rssSubscriptionId != null) {
                { imageUrl ->
                    scope.launch {
                        val coverKey = when {
                            tagId != null -> ContentCoverRepository.Key(
                                ContentCoverRepository.TargetType.TagManga,
                                tagId.value.toLong(),
                            )
                            rssSubscriptionId != null -> ContentCoverRepository.Key(
                                ContentCoverRepository.TargetType.RssSearch,
                                rssSubscriptionId,
                            )
                            else -> null
                        }
                        if (coverKey == null) return@launch
                        val saved = contentCoverRepository.setManualCover(
                            coverKey,
                            imageUrl,
                        )
                        if (saved) feedbackController.post(i18n("已設為封面"))
                    }
                }
            } else null,
            onMessage = { message ->
                scope.launch {
                    feedbackController.post(message)
                }
            },
            onDismiss = { showContextMenu = false },
            isBottomSheet = true
        )

    }
}
