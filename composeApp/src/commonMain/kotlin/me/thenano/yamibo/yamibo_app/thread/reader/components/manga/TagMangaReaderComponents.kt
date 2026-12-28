package me.thenano.yamibo.yamibo_app.thread.reader.components.manga

import me.thenano.yamibo.yamibo_app.SmartComicProgress
import me.thenano.yamibo.yamibo_app.repository.settings.ReadingMode
import androidx.compose.ui.text.style.TextAlign
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSmallActionButton
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip

import me.thenano.yamibo.yamibo_app.i18n.i18n

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.value.ThreadId
import me.thenano.yamibo.yamibo_app.repository.ChapterStateRepository
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.thread.reader.components.CatalogBookMarkActionDialog
import me.thenano.yamibo.yamibo_app.thread.components.chapterPageProgressLabel

/** Interstitial page between chapters */
@Composable
internal fun InterstitialCard(prevTitle: String?, nextTitle: String?, isEnd: Boolean, isPrev: Boolean, readingMode: ReadingMode) {
    Box(
        modifier = Modifier.fillMaxSize().background(Color.Black).padding(32.dp), contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (isPrev) {
                if (isEnd) {
                    Text(i18n("已經是第一話"), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (nextTitle != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            i18n("目前章節：{}", nextTitle),
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Text(i18n("上一話"), color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        prevTitle ?: "",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    val arrow = when (readingMode) {
                        ReadingMode.SINGLE_LTR, ReadingMode.DOUBLE_LTR -> "◀"
                        ReadingMode.SINGLE_RTL, ReadingMode.DOUBLE_RTL -> "▶"
                        else -> "▲"
                    }
                    Text(arrow, color = Color.White.copy(alpha = 0.4f), fontSize = 24.sp)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        i18n("「{}」開始", (nextTitle ?: "")),
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else {
                if (isEnd) {
                    Text(i18n("已讀完所有章節"), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    if (prevTitle != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            i18n("最後章節：{}", prevTitle),
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    Text(
                        i18n("「{}」結束", (prevTitle ?: "")),
                        color = Color.White.copy(alpha = 0.6f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    val arrow = when (readingMode) {
                        ReadingMode.SINGLE_LTR, ReadingMode.DOUBLE_LTR -> "▶"
                        ReadingMode.SINGLE_RTL, ReadingMode.DOUBLE_RTL -> "◀"
                        else -> "▼"
                    }
                    Text(arrow, color = Color.White.copy(alpha = 0.4f), fontSize = 24.sp)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        i18n("下一話"), color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        nextTitle ?: "",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
internal fun PagerNeighborStatus(
    forward: Boolean, failure: String?, retry: () -> Unit, openCatalog: () -> Unit, cancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = YamiboTheme.colors
    Surface(
        modifier = modifier.navigationBarsPadding().padding(16.dp),
        color = colors.creamSurface,
        contentColor = colors.textDark,
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (failure == null) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), color = colors.brownPrimary)
            }
            Text(
                failure ?: if (forward) i18n("下一話") else i18n("上一話"),
                modifier = Modifier.weight(1f, fill = false),
            )
            if (failure != null) {
                YamiboSmallActionButton(i18n("重試"), onClick = retry)
                YamiboSmallActionButton(i18n("目錄"), onClick = openCatalog)
            }
            YamiboSmallActionButton(i18n("取消"), onClick = cancel)
        }
    }
}

@Composable
internal fun StripNeighborStatus(error: String?, retry: () -> Unit, openCatalog: () -> Unit) {
    val colors = YamiboTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().background(colors.creamSurface).padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (error == null) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), color = colors.brownPrimary)
        } else {
            Text(error, color = colors.textStrong)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YamiboSmallActionButton(i18n("重試"), onClick = retry)
                YamiboSmallActionButton(i18n("目錄"), onClick = openCatalog)
            }
        }
    }
}

/** Chapter navigation panel for Tag */
@Composable
internal fun AnimatedVisibilityScope.TagCatalogPanel(
    totalPages: Int,
    loadedThreadsByPage: Map<Int, List<ThreadSummary>>,
    currentTagPage: Int,
    currentThreadId: ThreadId?,
    chapterStates: Map<Long, ChapterStateRepository.Entry> = emptyMap(),
    smartProgress: Map<Long, SmartComicProgress> = emptyMap(),
    onSetSmartChapterRead: ((ThreadSummary, Boolean) -> Unit)? = null,
    smartDescending: Boolean? = null,
    onReverse: () -> Unit = {},
    onRefresh: () -> Unit = {},
    loading: Boolean = false,
    error: String? = null,
    onPageOrThreadClick: (Int, ThreadSummary?) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = YamiboTheme.colors
    var expandedPages by remember { mutableStateOf(setOf(currentTagPage)) }

    var actionChapter by remember { mutableStateOf<ThreadSummary?>(null) }
    actionChapter?.let { chapter ->
        val id = chapter.tid.value.toLong()
        val comic = smartProgress[id]
        val isRead = comic?.finished == 1L
        val hasProgress = (comic?.imageCount ?: 0L) > 0L
        fun choose(read: Boolean) {
            actionChapter = null
            onSetSmartChapterRead?.invoke(chapter, read)
        }
        CatalogBookMarkActionDialog(
            read = isRead,
            hasProgress = !isRead && hasProgress,
            onDismiss = { actionChapter = null },
            onMarkRead = { choose(true) },
            onMarkUnread = { choose(false) },
        )
    }
    // Auto expand current page when it changes
    LaunchedEffect(currentTagPage) {
        if (!expandedPages.contains(currentTagPage)) {
            expandedPages = expandedPages + currentTagPage
        }
    }

    val scrimOpacity by transition.animateFloat(transitionSpec = { tween(200) }) { state ->
        if (state == EnterExitState.Visible) 0.5f else 0f
    }
    Box(
        modifier = Modifier.fillMaxSize().drawBehind { drawRect(Color.Black, alpha = scrimOpacity) }.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) { onDismiss() })

    // Panel
    Box(
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
            .fillMaxWidth(0.8f).fillMaxHeight()
            .animateEnterExit(
                enter = slideInHorizontally(tween(250)) { -it } + fadeIn(tween(200)),
                exit = slideOutHorizontally(tween(250)) { -it } + fadeOut(tween(200)),
            )
            .background(colors.creamBackground, RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp))
    ) {
        Column {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    i18n("章節列表"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.textDark
                )
                IconButton(onClick = onDismiss) {
                    Text(
                        text = "✕", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = colors.textDark
                    )
                }
            }

            HorizontalDivider(color = colors.brownPrimary.copy(alpha = 0.15f))

            if (smartDescending != null) {
                Row(modifier = Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YamiboActionChip(if (smartDescending) i18n("降冪") else i18n("升冪"), onReverse)
                    YamiboActionChip(if (loading) i18n("載入中") else if (error != null) i18n("重試") else i18n("重新整理"),
                        onRefresh, enabled = !loading)
                }
                if (error != null) Text(error, color = colors.textDark, modifier = Modifier.padding(12.dp))
                val chapters = loadedThreadsByPage[1].orEmpty()
                val ordered = remember(chapters, smartDescending) { if (smartDescending) chapters.asReversed() else chapters }
                val active = remember(ordered, currentThreadId) { ordered.indexOfFirst { it.tid == currentThreadId } }
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = active.coerceAtLeast(0))
                LaunchedEffect(smartDescending, chapters, currentThreadId) {
                    if (active >= 0 && (listState.firstVisibleItemIndex != active || listState.firstVisibleItemScrollOffset != 0)) {
                        listState.scrollToItem(active)
                    }
                }
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(ordered, key = { it.tid.value }) { thread ->
                        CatalogChapterRow(thread, thread.tid == currentThreadId, null, smartProgress[thread.tid.value.toLong()],
                            onLongPress = onSetSmartChapterRead?.let { { actionChapter = thread } }) {
                            onPageOrThreadClick(1, thread)
                        }
                    }
                }
                return@Column
            }
            // Thread list
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(totalPages) { index ->
                    val page = index + 1
                    val isExpanded = expandedPages.contains(page)
                    val isLoaded = loadedThreadsByPage.containsKey(page)

                    val rotation by animateFloatAsState(
                        targetValue = if (isExpanded) 180f else 0f,
                        label = "page_chevron"
                    )

                    Column {
                        // Page Header
                        Surface(
                            color = if (isExpanded) colors.brownLight.copy(alpha = 0.1f) else colors.creamBackground,
                            onClick = {
                                expandedPages = if (isExpanded) expandedPages - page else expandedPages + page
                                if (!isLoaded) {
                                    onPageOrThreadClick(page, null)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = i18n("第 {} 頁", page),
                                    color = colors.brownPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp
                                )
                                Text(
                                    text = "▲",
                                    modifier = Modifier.graphicsLayer { rotationZ = rotation },
                                    color = colors.brownPrimary.copy(alpha = 0.6f),
                                    fontSize = 12.sp
                                )
                            }
                        }

                        // Content List (Expanded)
                        AnimatedVisibility(
                            visible = isExpanded,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            if (!isLoaded) {
                                Box(
                                    modifier = Modifier.fillMaxWidth().height(60.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        color = colors.brownDeep,
                                        strokeWidth = 2.dp
                                    )
                                }
                            } else {
                                val pageThreads = loadedThreadsByPage[page] ?: emptyList()
                                Column(modifier = Modifier.fillMaxWidth().background(colors.creamSurface)) {
                                    pageThreads.forEachIndexed { threadIndex, thread ->
                                        CatalogChapterRow(thread, thread.tid == currentThreadId, chapterStates[thread.tid.value.toLong()]) {
                                            onPageOrThreadClick(page, thread)
                                        }
                                        if (threadIndex < pageThreads.lastIndex) {
                                            HorizontalDivider(
                                                modifier = Modifier.padding(horizontal = 24.dp),
                                                color = colors.brownPrimary.copy(alpha = 0.08f)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = colors.brownPrimary.copy(alpha = 0.15f))
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogChapterRow(
    thread: ThreadSummary,
    isCurrentThread: Boolean,
    chapterState: ChapterStateRepository.Entry?,
    comic: SmartComicProgress? = null,
    onLongPress: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = YamiboTheme.colors
    val isRead = comic?.finished == 1L || chapterState?.read == true
    val progressText = comic?.takeIf { it.imageCount > 0L }?.let { "${it.imageIndex + 1}/${it.imageCount}" } ?: chapterState?.chapterPageProgressLabel()
    Surface(
        color = if (isCurrentThread) colors.brownLight.copy(alpha = 0.15f) else colors.creamSurface,
        contentColor = colors.textDark,
        modifier = Modifier.fillMaxWidth().alpha(if (isRead) 0.6f else 1f)
            .then(if (onLongPress == null) Modifier.clickable(onClick = onClick)
                else Modifier.combinedClickable(onClick = onClick, onLongClick = onLongPress))
    ) {
        Row(
            modifier = Modifier
                .let {
                    if (isCurrentThread) {
                        it.drawBehind {
                            drawRect(
                                color = colors.brownPrimary,
                                size = size.copy(width = 4.dp.toPx())
                            )
                        }
                    } else it
                }
                .padding(
                    horizontal = 24.dp,
                    vertical = if (isCurrentThread) 14.dp else 12.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = thread.title,
                color = if (isCurrentThread) colors.textStrong else colors.textDark,
                fontSize = 14.sp,
                fontWeight = if (isCurrentThread) FontWeight.Bold else FontWeight.Normal,
                modifier = Modifier.weight(1f)
            )
            if (comic?.finished == 1L) {
                Text(i18n("已讀"), color = colors.textDark, fontSize = 11.sp)
            }
            if (!isRead && progressText != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = progressText,
                    color = colors.orangeAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}
