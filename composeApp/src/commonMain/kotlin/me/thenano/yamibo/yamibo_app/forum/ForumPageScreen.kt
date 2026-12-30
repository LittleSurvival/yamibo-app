package me.thenano.yamibo.yamibo_app.forum

import YamiboIcons
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.page.ForumPage
import io.github.littlesurvival.dto.query.ForumOrder
import io.github.littlesurvival.dto.query.ForumQuery
import io.github.littlesurvival.dto.value.ForumId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.IMainScreen
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAppTaskManager
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalForumRepository
import me.thenano.yamibo.yamibo_app.MainTab
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSingleSelectDialog
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboDetailedErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.feedback.shimmer
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBarIconAction
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.favorite.WebsiteFavoriteDialog
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackDuration
import me.thenano.yamibo.yamibo_app.forum.components.*
import me.thenano.yamibo.yamibo_app.forum.search.ISearchScreen
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.IInAppLinkResolvingScreen
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.ScreenId
import me.thenano.yamibo.yamibo_app.navigation.StatusBarScrollToTop
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.task.AppTaskKey
import me.thenano.yamibo.yamibo_app.thread.editor.IForumEditorScreen
import me.thenano.yamibo.yamibo_app.userspace.IUserSpaceScreen

/** Forum page state */
private sealed interface ForumState {
    data object Loading : ForumState
    data class Success(val page: ForumPage) : ForumState
    data class Error(val message: String, val page: Int) : ForumState
}

private data class ForumPageSnapshot(
    val state: ForumState,
    val query: ForumQuery,
)

/** Main Forum Screen Entry */
@Composable
fun ForumPageScreen(fid: ForumId, name: String, screenId: ScreenId, initialPage: Int = 1) {
    val errorMessages = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    val forumRepository = LocalForumRepository.current
    val authRepository = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val feedbackController = LocalAppFeedbackController.current
    val appTaskManager = LocalAppTaskManager.current
    val favoriteForums by forumRepository.favoriteForums.collectAsState()
    val isFavoriteForum = fid in favoriteForums

    var state by remember { mutableStateOf<ForumState>(ForumState.Loading) }
    val revisions by forumRepository.forumRevisions.collectAsState()
    var query by remember(fid) { mutableStateOf(ForumQuery(fid, page = initialPage.coerceAtLeast(1))) }
    var isRefreshing by remember { mutableStateOf(false) }
    var groupFavorite by remember { mutableStateOf(false) }
    var showDetails by remember { mutableStateOf(false) }
    val threadOpener = rememberForumThreadOpener()
    var chooseMode by remember { mutableStateOf(false) }
    var showOrderDialog by remember { mutableStateOf(false) }
    var showFilterDialog by remember { mutableStateOf(false) }
    var loadGeneration by remember { mutableIntStateOf(0) }
    val pageHistory = remember { mutableStateListOf<ForumPageSnapshot>() }

    suspend fun loadPage(request: ForumQuery, generation: Int, refresh: Boolean = false) {
        if (generation != loadGeneration) return
        query = request
        val cached = if (refresh) null else forumRepository.getCachedForumPage(request)
        val result = cached?.let { YamiboResult.Success(it) } ?: forumRepository.fetchForum(request)
        if (generation != loadGeneration) return
        isRefreshing = false
        if (result is YamiboResult.Success) {
            query = request.copy(page = result.value.pagination.page)
            state = ForumState.Success(result.value)
        } else {
            val message = errorMessages.resolve(result)
            if (generation != loadGeneration) return
            if (refresh) feedbackController.post(i18n("刷新失敗：{}", message))
            else state = ForumState.Error(message, request.page)
        }
    }

    fun restorePreviousPage(): Boolean {
        val snapshot = pageHistory.removeLastOrNull() ?: return false
        loadGeneration += 1
        isRefreshing = false
        state = snapshot.state
        query = snapshot.query
        return true
    }

    fun requestPage(next: ForumQuery, refresh: Boolean = false) {
        val generation = ++loadGeneration
        isRefreshing = refresh
        if (!refresh) state = ForumState.Loading
        scope.launch { loadPage(next, generation, refresh) }
    }

    fun navigateToPage(page: Int) {
        if (page == query.page || page <= 0) return
        pageHistory.add(ForumPageSnapshot(state, query))
        requestPage(query.copy(page = page))
    }

    LaunchedEffect(fid, revisions[fid]) {
        pageHistory.clear()
        state = ForumState.Loading
        loadPage(query, ++loadGeneration)
    }

    DisposableEffect(navigator, screenId) {
        val handler = {
            if (navigator.currentScreen.id == screenId) restorePreviousPage() else false
        }
        navigator.backHandlers.add(handler)
        onDispose { navigator.backHandlers.remove(handler) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.creamBackground,
        topBar = {
            /** Sticky top bar: back + forum name (always visible) */
            val forumName =
                when (val s = state) {
                    is ForumState.Success -> s.page.forum.name
                    else -> name
                }
            ForumTopBar(
                title = forumName,
                canPostThread = (state as? ForumState.Success)?.page?.let { it.viewer.isLoggedIn && it.permissions.canPostThread } == true,
                onReadingMode = { chooseMode = true },
                onBack = { if (!restorePreviousPage()) navigator.pop() },
                onSearch = { navigator.navigate(ISearchScreen(fid)) },
                onPostThread = {
                    navigator.navigate(IForumEditorScreen(fid))
                },
                onStarClick = star@{
                    if ((state as? ForumState.Success)?.page?.forum?.isGroup == true) {
                        groupFavorite = true
                        return@star
                    }
                    val formHash = authRepository.currentFormHash()
                    if (formHash == null) {
                        feedbackController.post(
                            message = i18n("未登入，請先登入後再收藏"),
                            duration = AppFeedbackDuration.Short
                        )
                        return@star
                    }
                    val feedbackGroup = "forum-favorite:${fid.value}"
                    appTaskManager.launch(
                        key = AppTaskKey("forum-favorite-toggle:${fid.value}"),
                    ) {
                        if (isFavoriteForum) {
                            feedbackController.post(i18n("正在解除本版收藏..."), groupKey = feedbackGroup)
                            val result = forumRepository.removeFavorite(fid, formHash)
                            feedbackController.post(
                                message = if (result is YamiboResult.Success) {
                                    i18n("已解除本版收藏")
                                } else {
                                    i18n(errorMessages.resolve(result))
                                },
                                groupKey = feedbackGroup,
                            )
                        } else {
                            feedbackController.post(i18n("正在收藏本版..."), groupKey = feedbackGroup)
                            val result = forumRepository.addFavorite(fid, formHash)
                            feedbackController.post(
                                message = if (result is YamiboResult.Success) {
                                    i18n("已收藏本版")
                                } else {
                                    i18n(errorMessages.resolve(result))
                                },
                                groupKey = feedbackGroup,
                            )
                        }
                    }
                },
                isFavorite = isFavoriteForum,
                onHomeClick = {
                    navigator.popToRoot()
                    navigator.replace(IMainScreen(MainTab.Home))
                },
                onFavoriteClick = {
                    navigator.popToRoot()
                    navigator.replace(IMainScreen(MainTab.Favorite))
                }
            )
        }
    ) { paddingValues ->
        Box(
            modifier =
                Modifier.padding(paddingValues)
                    .fillMaxSize()
                    .background(colors.creamBackground)
        ) {
            when (val current = state) {
                is ForumState.Loading -> ForumLoadingSkeleton()
                is ForumState.Error ->
                    ForumErrorContent(
                        message = current.message,
                        onRetry = {
                            requestPage(query.copy(page = current.page))
                        }
                    )

                is ForumState.Success ->
                    PullToRefreshBox(
                        isRefreshing = isRefreshing,
                        onRefresh = { requestPage(query, refresh = true) },
                        modifier = Modifier.fillMaxSize()
                    ) {
                        ForumContent(
                            forumPage = current.page,
                            query = query,
                            onShowDetails = { showDetails = true },
                            onShowOrderDialog = { showOrderDialog = true },
                            onShowFilterDialog = { showFilterDialog = true },
                            onPageChange = ::navigateToPage,
                            onSubForumClick = { subFid, subName ->
                                navigator.navigate(IForumScreen(subFid, subName))
                            },
                            onAnnouncementClick = {
                                current.page.announcement?.url?.takeIf(String::isNotBlank)?.let { url ->
                                    navigator.navigate(IInAppLinkResolvingScreen(normalizeYamiboUrl(url)))
                                } ?: run { showDetails = true }
                            },
                            onThreadClick = { thread ->
                                threadOpener.open(thread.listing?.viewTid ?: thread.tid, thread.title, summary = thread, neighbors = current.page.threads, listedIn = fid)
                            },
                            onAuthorClick = { user ->
                                navigator.navigate(IUserSpaceScreen(user.uid, user.name))
                            },
                        )
                    }
            }
        }
    }

    fun applyQuery(next: ForumQuery) {
        pageHistory.clear()
        requestPage(next.copy(page = 1))
    }

    val current = (state as? ForumState.Success)?.page
    if (chooseMode) ForumReadingDialog(fid) { chooseMode = false }
    if (showOrderDialog && current != null) {
        ForumOrderDialog(
            options = current.orderOptions(),
            selected = query.order,
            onDismiss = { showOrderDialog = false },
            onSelect = { order ->
                showOrderDialog = false
                applyQuery(query.copy(order = order).withOrderFilter())
            },
        )
    }
    if (showFilterDialog && current != null) {
        ForumFiltersDialog(current, query, onDismiss = { showFilterDialog = false }) { next ->
            showFilterDialog = false
            applyQuery(next)
        }
    }
    if (groupFavorite) WebsiteFavoriteDialog(FavoriteTarget.Group(fid), onDismiss = { groupFavorite = false })
    if (showDetails && current != null) {
        ForumDetailsDialog(current, onDismiss = { showDetails = false })
    }
}

@Composable
private fun ForumTopBar(
    title: String,
    isFavorite: Boolean,
    canPostThread: Boolean,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onReadingMode: () -> Unit,
    onPostThread: () -> Unit,
    onStarClick: () -> Unit,
    onHomeClick: () -> Unit,
    onFavoriteClick: () -> Unit
) {
    val colors = YamiboTheme.colors
    var showMenu by remember { mutableStateOf(false) }

    YamiboTopBar(
        title = title,
        titleFontSize = 18,
        onBack = onBack,
    ) {
            YamiboTopBarIconAction(
                YamiboIcons.Search, i18n("搜尋"), onSearch,
                iconSize = 28, iconModifier = Modifier.offset(y = 6.dp),
            )
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        imageVector = YamiboIcons.ThreeDots,
                        contentDescription = i18n("更多"),
                        tint = Color.White,
                        modifier = Modifier.size(24.dp).offset(y = 1.dp)
                    )
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                    modifier = Modifier.background(colors.creamSurface)
                ) {
                    DropdownMenuItem(
                        text = { Text(i18n("板塊閱讀模式"), color = colors.textStrong) },
                        leadingIcon = {
                            Icon(YamiboIcons.Setting, contentDescription = null, tint = colors.brownPrimary)
                        },
                        onClick = { showMenu = false; onReadingMode() },
                    )
                    if (canPostThread) {
                        DropdownMenuItem(
                            text = { Text(i18n("發表帖子"), color = colors.textStrong) },
                            leadingIcon = {
                                Icon(
                                    imageVector = YamiboIcons.EditOrSign,
                                    contentDescription = null,
                                    tint = colors.brownPrimary
                                )
                            },
                            onClick = {
                                showMenu = false
                                onPostThread()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                i18n(if (isFavorite) "解除收藏" else "收藏本版"),
                                color = colors.textStrong,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isFavorite) YamiboIcons.StarFilled else YamiboIcons.StarOutline,
                                contentDescription = null,
                                tint = colors.brownPrimary
                            )
                        },
                        onClick = {
                            showMenu = false
                            onStarClick()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(i18n("跳轉到首頁"), color = colors.textStrong) },
                        leadingIcon = {
                            Icon(
                                imageVector = YamiboIcons.Home,
                                contentDescription = null,
                                tint = colors.brownPrimary
                            )
                        },
                        onClick = {
                            showMenu = false
                            onHomeClick()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(i18n("跳轉到收藏"), color = colors.textStrong) },
                        leadingIcon = {
                            Icon(
                                imageVector = YamiboIcons.Explore,
                                contentDescription = null,
                                tint = colors.brownPrimary
                            )
                        },
                        onClick = {
                            showMenu = false
                            onFavoriteClick()
                        }
                    )
                }
            }
    }
}

/** Forum Content (scrollable body below sticky top bar) */
@Composable
private fun ForumContent(
    forumPage: ForumPage,
    query: ForumQuery,
    onShowDetails: () -> Unit,
    onShowOrderDialog: () -> Unit,
    onShowFilterDialog: () -> Unit,
    onPageChange: (Int) -> Unit,
    onSubForumClick: (ForumId, String) -> Unit,
    onAnnouncementClick: () -> Unit,
    onThreadClick: (ThreadSummary) -> Unit,
    onAuthorClick: (User) -> Unit,
) {
    val (pinned, threads) = remember(forumPage) {
        val sticky = forumPage.sections.stickyThreadIds.toSet()
        forumPage.threads.partition { it.tid in sticky || it.listing?.isSticky == true }
    }
    val announcement = forumPage.announcement?.takeIf { it.displayedOnThisPage }
    key(forumPage.pagination.page) {
        val topScrollState = rememberLazyListState()
        StatusBarScrollToTop { topScrollState.scrollToItem(0) }
        LazyColumn(state = topScrollState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            /** forum stats bar */
            item {
                ForumStatsBar(
                    forum = forumPage.forum,
                    selectedOrderType = query.order,
                    filterLabel = query.filterLabel(forumPage),
                    showOrder = forumPage.orderOptions().isNotEmpty(),
                    onDetailsClick = onShowDetails,
                    onOrderClick = onShowOrderDialog,
                    onFilterClick = onShowFilterDialog,
                )
            }

            /** sub forums */
            if (forumPage.subForums.isNotEmpty()) {
                item { SubForumRow(subForums = forumPage.subForums, onClick = onSubForumClick) }
            }

            /** pinned items */
            if (announcement != null || pinned.isNotEmpty()) {
                item { PinnedSection(announcement, pinned, onAnnouncementClick, onThreadClick) }
            }

            /** thread list */
            items(threads, key = { it.tid.value }) { thread ->
                ThreadCard(
                    thread = thread,
                    onClick = { onThreadClick(thread) },
                    onAuthorClick = onAuthorClick,
                )
            }

            if (forumPage.subForums.isEmpty() && announcement == null && forumPage.threads.isEmpty()) {
                item {
                    YamiboEmptyContent(
                        message = i18n("版塊暫無內容"),
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 80.dp),
                    )
                }
            }

            /** page navigation */
            item { YamiboPageNavigation(pageNav = forumPage.pagination, onPageChange = onPageChange) }
        }
    }
}

private fun ForumPage.orderOptions(): List<ForumOrder> = buildList {
    val allowed = filters.allowedOrderBy
    if ("lastpost" in allowed) add(ForumOrder.LastPost)
    if ("dateline" in allowed) add(ForumOrder.Created)
    if ("replies" in allowed) add(ForumOrder.Replies)
    if ("views" in allowed) add(ForumOrder.Views)
    if ("recommends" in allowed) add(ForumOrder.Recommendations)
    if ("heats" in allowed) add(ForumOrder.Heat)
}

@Composable
private fun ForumOrderDialog(
    options: List<ForumOrder>,
    selected: ForumOrder?,
    onDismiss: () -> Unit,
    onSelect: (ForumOrder?) -> Unit,
) {
    ForumOptionDialog(
        title = i18n("排序"),
        defaultLabel = i18n("全部"),
        options = options,
        selected = selected,
        optionLabel = { it.label() },
        onDismiss = onDismiss,
        onSelect = onSelect,
    )
}

@Composable
private fun <T> ForumOptionDialog(
    title: String,
    defaultLabel: String,
    options: List<T>,
    selected: T?,
    optionLabel: (T) -> String,
    onDismiss: () -> Unit,
    onSelect: (T?) -> Unit,
) {
    val visibleOptions = options
        .distinctBy(optionLabel)
        .filterNot { optionLabel(it) == defaultLabel }

    YamiboSingleSelectDialog(
        title = title,
        options = listOf<T?>(null) + visibleOptions,
        selected = selected,
        onDismiss = onDismiss,
        onSelect = onSelect,
        label = { it?.let(optionLabel) ?: defaultLabel },
        dismissOnSelect = true,
        footer = null,
    )
}

/** Loading skeleton */
@Composable
private fun ForumLoadingSkeleton() {
    val colors = YamiboTheme.colors
    val shimmerColor = colors.brownLight

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val shimmerAnim = rememberInfiniteTransition(label = "forum_shimmer")
        val shimmerX = shimmerAnim.animateFloat(
            initialValue = -widthPx,
            targetValue = widthPx * 2f,
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
            label = "forum_shimmer_x"
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize().background(colors.creamBackground),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Box(
                    modifier =
                        Modifier.fillMaxWidth()
                            .height(70.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .shimmer(shimmerColor, shimmerX)
                )
            }
            items(6) {
                Box(
                    modifier =
                        Modifier.fillMaxWidth()
                            .height(100.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .shimmer(shimmerColor, shimmerX)
                )
            }
        }
    }
}

/** Error content */
@Composable
private fun ForumErrorContent(message: String, onRetry: () -> Unit) {
    val colors = YamiboTheme.colors
    YamiboDetailedErrorContent(
        message = message,
        onRetry = onRetry,
        titleColor = colors.textOnSurface,
        retryContentColor = colors.textOnDeepHigh,
        retryHorizontalPadding = 24.dp,
    )
}
