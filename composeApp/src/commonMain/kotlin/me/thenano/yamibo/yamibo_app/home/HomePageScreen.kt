package me.thenano.yamibo.yamibo_app.home

import YamiboIcons
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.compose.SubcomposeAsyncImage
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ForumSummary
import io.github.littlesurvival.dto.page.HomePage
import io.github.littlesurvival.dto.page.HotRecommendations
import io.github.littlesurvival.dto.page.SwiperItem
import io.github.littlesurvival.dto.value.ThreadId
import io.ktor.http.Url
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAppSettingsRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalForumRepository
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboDetailedErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.shimmer
import me.thenano.yamibo.yamibo_app.components.layout.LocalMainSidebarVisible
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboHomeTopBar
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboMainTabIconAction
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboMainTabTopBar
import me.thenano.yamibo.yamibo_app.components.layout.centeredFeed
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.event.AppEventBus
import me.thenano.yamibo.yamibo_app.event.events.LoginSuccessEvent
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackDuration
import me.thenano.yamibo.yamibo_app.forum.IForumScreen
import me.thenano.yamibo.yamibo_app.forum.rememberForumThreadOpener
import me.thenano.yamibo.yamibo_app.forum.search.ISearchScreen
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.StatusBarScrollToTop
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.util.rememberImageRequest
import me.thenano.yamibo.yamibo_app.util.state
import org.jetbrains.compose.resources.painterResource
import yamibo_app.composeapp.generated.resources.Res
import yamibo_app.composeapp.generated.resources.logo_homepage
import kotlin.time.Duration.Companion.seconds

/** Sealed state for the home page */
internal sealed interface HomeState {
    data class Loading(val networkError: String? = null) : HomeState
    data class Success(val page: HomePage) : HomeState
    data class Error(val message: String) : HomeState
}

internal fun HomeState.afterRefresh(result: YamiboResult<HomePage>, failureMessage: String = result.message()): HomeState = when (result) {
    is YamiboResult.Success -> HomeState.Success(result.value)
    else -> this as? HomeState.Success ?: HomeState.Error(i18n(failureMessage))
}

/** A failed request consumes at most one retry per newly available network path. */
private class HomeNetworkRecovery {
    var available by mutableStateOf(false)
        private set
    private var generation by mutableStateOf(0L)
    private var failedRequestGeneration by mutableStateOf<Long?>(null)

    val retryReady: Boolean
        get() = available && failedRequestGeneration?.let { it < generation } == true

    fun returnedToForeground() {
        if (available && failedRequestGeneration == generation) generation++
    }

    fun availabilityChanged(isAvailable: Boolean) {
        if (isAvailable && !available) generation++
        available = isAvailable
    }

    fun requestStarted(): Long {
        failedRequestGeneration = null
        return generation
    }

    fun requestFailed(requestGeneration: Long, isNetworkFailure: Boolean) {
        failedRequestGeneration = requestGeneration.takeIf { isNetworkFailure }
    }
}

/** Main Entry */
@Composable
fun HomePageScreen(
    onNewMessageStatusChange: (Boolean) -> Unit = {},
) {
    val errorMessages = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    val forumRepository = LocalForumRepository.current
    val userSpaceRepository = LocalUserSpaceRepository.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val feedbackController = LocalAppFeedbackController.current

    var state by remember { mutableStateOf<HomeState>(HomeState.Loading()) }
    var unreadRevision by remember { mutableStateOf(0) }
    var isRefreshing by remember { mutableStateOf(false) }
    var isFetching by remember { mutableStateOf(false) }
    val requestMutex = remember { Mutex() }
    val recovery = remember { HomeNetworkRecovery() }
    val networkAvailability = remember { homeNetworkAvailability() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var isForeground by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            val resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (resumed && !isForeground) recovery.returnedToForeground()
            isForeground = resumed
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    suspend fun loadHomePage(
        initialLoad: Boolean = false,
        afterLogin: Boolean = false,
        automaticRetry: Boolean = false,
    ) {
        if (afterLogin) requestMutex.lock() else if (!requestMutex.tryLock()) return
        if (automaticRetry && (!recovery.retryReady || !isForeground)) {
            requestMutex.unlock()
            return
        }
        isFetching = true
        val requestGeneration = recovery.requestStarted()
        try {
            if (initialLoad) forumRepository.getCachedHomePage()?.let { state = HomeState.Success(it) }
            val hadContent = state is HomeState.Success
            isRefreshing = hadContent && !initialLoad && !automaticRetry
            if (!hadContent) state = HomeState.Loading()
            val result = forumRepository.fetchHomePage()
            if (result is YamiboResult.Success) {
                state = HomeState.Success(result.value)
                unreadRevision++
            } else {
                val reason = (result as? YamiboResult.Failure)?.reason.orEmpty()
                val networkFailure = reason == "REST request failed" || reason.startsWith("[Network]")
                recovery.requestFailed(requestGeneration, networkFailure)
                val failureMessage = errorMessages.resolve(result)
                state = if (!hadContent && networkFailure && networkAvailability != null &&
                    (!recovery.available || recovery.retryReady || reason.contains("Code=-1009"))
                ) {
                    HomeState.Loading(networkError = i18n(failureMessage))
                } else {
                    state.afterRefresh(result, failureMessage)
                }
                if (!initialLoad && !automaticRetry && hadContent) {
                    feedbackController.post(
                        message = i18n(failureMessage),
                        duration = AppFeedbackDuration.Short,
                    )
                }
            }
        } finally {
            isFetching = false
            isRefreshing = false
            requestMutex.unlock()
        }
    }

    LaunchedEffect(Unit) {
        networkAvailability?.distinctUntilChanged()?.collect(recovery::availabilityChanged)
    }

    /** A path can recover before the failed request finishes; retain that transition. */
    LaunchedEffect(recovery.retryReady, isForeground, isFetching) {
        if (recovery.retryReady && isForeground && !isFetching) {
            scope.launch { loadHomePage(automaticRetry = true) }
        }
    }

    // Keep the same skeleton during a brief outage, then offer the usual retry action.
    val pendingError = (state as? HomeState.Loading)?.networkError
    LaunchedEffect(pendingError, isForeground) {
        if (pendingError != null && isForeground) {
            delay(10.seconds)
            if ((state as? HomeState.Loading)?.networkError == pendingError) {
                state = HomeState.Error(pendingError)
            }
        }
    }

    /** Initial load: show cache immediately, then refresh once so message badge is current. */
    LaunchedEffect(Unit) { loadHomePage(initialLoad = true) }

    LaunchedEffect(Unit) {
        AppEventBus.events.collect { event ->
            if (event == LoginSuccessEvent) loadHomePage(afterLogin = true)
        }
    }

    LaunchedEffect(unreadRevision) {
        if (unreadRevision == 0) return@LaunchedEffect
        val page = (state as? HomeState.Success)?.page ?: return@LaunchedEffect
        if (!page.viewer.isLoggedIn) {
            onNewMessageStatusChange(false)
        } else {
            val unread = (userSpaceRepository.fetchUnread() as? YamiboResult.Success)?.value ?: return@LaunchedEffect
            onNewMessageStatusChange(unread.pm || unread.notice)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(colors.creamBackground)) {
        when (val currentState = state) {
            is HomeState.Loading -> LoadingSkeleton()
            is HomeState.Error ->
                ErrorContent(
                    message = currentState.message,
                    onRetry = {
                        scope.launch { loadHomePage() }
                    }
                )

            is HomeState.Success ->
                PullToRefreshBox(
                    isRefreshing = isRefreshing,
                    onRefresh = {
                        scope.launch { loadHomePage() }
                    },
                    modifier = Modifier.fillMaxSize()
                ) {
                    HomeContent(homePage = currentState.page, onSearch = { navigator.navigate(ISearchScreen()) })
                }
        }

    }
}

/** Success Content */
@Composable
private fun HomeContent(homePage: HomePage, onSearch: () -> Unit) {
    val appSettingsRepo = LocalAppSettingsRepository.current
    val showSwiperImages = appSettingsRepo.showHomeSwiperImages.state()
    val banners = remember(homePage.mobileSwiper) {
        homePage.mobileSwiper.items.filterNot { it.imageUrl.isNullOrBlank() }
    }

    val topScrollState = rememberLazyListState()
    StatusBarScrollToTop { topScrollState.scrollToItem(0) }
    LazyColumn(state = topScrollState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        /** header banner */
        item { HomeHeader(onSearch = onSearch) }

        if (showSwiperImages && homePage.mobileSwiper.available && homePage.mobileSwiper.visible && banners.isNotEmpty()) {
            item(key = "home_swiper") {
                HomeSwiper(images = banners)
            }
        }

        if (homePage.favoriteForums.isNotEmpty()) {
            item(key = "favorite_forums") {
                CategorySection(i18n("我的收藏"), homePage.favoriteForums)
            }
        }

        val hot = homePage.hotRecommendations
        if (hot != null && hot.available && hot.visible && hot.items.any { it.tid.value > 0 }) {
            item(key = "recommendations") { HomeRecommendations(hot) }
        }

        /** categories */
        homePage.categories.forEachIndexed { index, category ->
            item(key = "cat_${category.fid.value}") {
                CategorySection(category.title, category.forums, initialExpanded = index < 3)
            }
        }
        item("site_totals") {
            val stats = homePage.stats
            Text(
                i18n("今日 {} 帖 · {} 主題 · 共 {} 帖", stats.todayPosts, stats.threads, stats.posts),
                modifier = Modifier.centeredFeed().padding(horizontal = 20.dp, vertical = 14.dp),
                color = YamiboTheme.colors.textOnBackground,
                fontSize = 12.sp,
            )
        }
    }
}

private val bannerThread = Regex("""/thread-(\d+)(?:-\d+)*\.html""")

private fun SwiperItem.linkedThread(): ThreadId? {
    if (tid.value > 0) return tid
    val link = linkUrl?.takeIf { hasLink && it.isNotBlank() } ?: return null
    val url = runCatching { Url(normalizeYamiboUrl(link)) }.getOrNull() ?: return null
    if (url.host != "bbs.yamibo.com") return null
    val raw = if (url.encodedPath == "/forum.php" && url.parameters["mod"] == "viewthread") {
        url.parameters["tid"]
    } else bannerThread.matchEntire(url.encodedPath)?.groupValues?.get(1)
    return raw?.toIntOrNull()?.takeIf { it > 0 }?.let(::ThreadId)
}

private fun SwiperItem.bannerUrl(): String {
    val image = normalizeYamiboUrl(imageUrl.orEmpty())
    // Discuz block paths are relative to the attachment directory.
    return if (image.startsWith("https://bbs.yamibo.com/block/") || image.startsWith("http://bbs.yamibo.com/block/")) {
        normalizeYamiboUrl("data/attachment/block/" + image.substringAfter("/block/"))
    } else image
}

@Composable
private fun HomeSwiper(images: List<SwiperItem>) {
    val colors = YamiboTheme.colors
    val threadOpener = rememberForumThreadOpener()
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { images.size })
    val page = pagerState.currentPage.coerceIn(0, images.lastIndex)
    val current = images.getOrNull(page) ?: return
    val currentTid = remember(current) { current.linkedThread() }

    LaunchedEffect(images, pagerState) {
        if (images.size <= 1) return@LaunchedEffect
        while (true) {
            delay(3.seconds)
            if (!pagerState.isScrollInProgress) {
                val nextPage = (pagerState.currentPage + 1) % images.size
                pagerState.animateScrollToPage(nextPage)
            }
        }
    }

    Column(
        modifier = Modifier
            .centeredFeed()
            .padding(horizontal = 12.dp)
            .padding(top = 10.dp, bottom = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2.63f)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.creamSurface)
                .clickable(
                    enabled = currentTid != null,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    currentTid?.let { tid ->
                        threadOpener.open(tid, current.title.ifBlank { i18n("首頁輪播圖") })
                    }
                },
        ) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                val target = images.getOrNull(index) ?: current
                key(target.imageUrl) {
                    SubcomposeAsyncImage(
                        model = rememberImageRequest(target.bannerUrl()),
                        contentDescription = i18n("首頁輪播圖"),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        loading = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .shimmer(colors.brownLight),
                            )
                        },
                        error = {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(colors.brownLight.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = i18n("圖片載入失敗"),
                                    color = colors.textDark.copy(alpha = 0.62f),
                                    fontSize = 13.sp,
                                )
                            }
                        },
                    )
                }
            }

            if (images.size > 1) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    images.forEachIndexed { index, _ ->
                        Box(
                            modifier = Modifier
                                .size(width = if (index == page) 18.dp else 6.dp, height = 6.dp)
                                .clip(RoundedCornerShape(50))
                                .background(
                                    if (index == page) Color.White else Color.White.copy(alpha = 0.55f)
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    scope.launch {
                                        pagerState.animateScrollToPage(index)
                                    }
                                },
                        )
                    }
                }
            }
        }
    }
}

/** Header Banner */
@Composable
private fun HomeHeader(onSearch: () -> Unit) {
    if (LocalMainSidebarVisible.current) {
        YamiboMainTabTopBar(title = i18n("首頁")) {
            YamiboMainTabIconAction(
                icon = YamiboIcons.Search,
                contentDescription = i18n("搜尋"),
                onClick = onSearch,
            )
        }
        return
    }
    YamiboHomeTopBar(
        logo = {
            Image(
                painter = painterResource(Res.drawable.logo_homepage),
                contentDescription = "logo_homepage",
                contentScale = ContentScale.FillHeight,
                modifier = Modifier.height(36.dp).offset(y = 2.dp)
            )
        },
    ) {
        IconButton(onClick = onSearch, modifier = Modifier.offset(y = 11.dp)) {
            Icon(
                imageVector = YamiboIcons.Search,
                contentDescription = i18n("搜尋"),
                tint = Color.White,
                modifier = Modifier.size(34.dp)
            )
        }
    }
}

/** Category Section (collapsible) */
@Composable
private fun CategorySection(title: String, forums: List<ForumSummary>, initialExpanded: Boolean = true) {
    HomeSection(title, initialExpanded) {
        forums.forEach { forum -> ForumCard(forum = forum) }
    }
}

@Composable
private fun HomeRecommendations(block: HotRecommendations) {
    val opener = rememberForumThreadOpener()
    val colors = YamiboTheme.colors
    val posts = remember(block) { block.items.filter { it.tid.value > 0 }.distinctBy { it.tid } }
    var showAll by rememberSaveable { mutableStateOf(false) }
    HomeSection(block.blockName.ifBlank { i18n("熱門推薦") }, true) {
        (if (showAll) posts else posts.take(3)).forEach { post ->
            Surface(
                onClick = { opener.open(post.tid, post.title, fid = post.forum.fid, authorId = post.author.uid) },
                color = colors.creamSurface,
                contentColor = colors.textStrong,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                    Text(post.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        listOf(post.forum.name, post.author.name, i18n("{} 則回覆", post.replies))
                            .filter(String::isNotBlank).joinToString(" · "),
                        fontSize = 12.sp, color = colors.textOnSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (posts.size > 3) {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                YamiboActionChip(
                    if (showAll) i18n("收合") else i18n("顯示全部 {} 篇", posts.size),
                    onClick = { showAll = !showAll },
                )
            }
        }
    }
}

@Composable
private fun HomeSection(title: String, initialExpanded: Boolean, content: @Composable () -> Unit) {
    val colors = YamiboTheme.colors
    var expanded by rememberSaveable { mutableStateOf(initialExpanded) }

    Column(modifier = Modifier.centeredFeed()) {
        /** category header bar */
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = Color.Transparent,
            onClick = { expanded = !expanded }
        ) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(
                            Brush.horizontalGradient(
                                colors =
                                    listOf(
                                        colors.brownDeep,
                                        colors.brownPrimary.copy(
                                            alpha = 0.85f
                                        )
                                    )
                            ),
                            shape = RoundedCornerShape(14.dp)
                        )
                        .padding(horizontal = 18.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                    val rotation by
                    animateFloatAsState(
                        targetValue = if (expanded) 180f else 0f,
                        animationSpec = tween(300),
                        label = "chevron_rotation"
                    )
                    Text(
                        text = "▼",
                        modifier = Modifier.graphicsLayer { rotationZ = rotation },
                        color = colors.orangeAccent,
                        fontSize = 14.sp
                    )
                }
            }
        }

        /** forums list */
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(300)) + fadeIn(tween(300)),
            exit = shrinkVertically(tween(250)) + fadeOut(tween(200))
        ) {
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .padding(bottom = 4.dp)
            ) { content() }
        }
    }
}

/** Forum Card */
@Composable
private fun ForumCard(forum: ForumSummary) {
    val colors = YamiboTheme.colors
    val navigator = LocalNavigator.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by
    animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1f,
        animationSpec = tween(150)
    )

    Card(
        modifier =
            Modifier.fillMaxWidth().padding(vertical = 4.dp).scale(scale).clickable(
                interactionSource = interactionSource,
                indication = null
            ) { navigator.navigate(IForumScreen(forum.fid, forum.name)) },
        shape = RoundedCornerShape(16.dp),
        elevation =
            CardDefaults.cardElevation(defaultElevation = 2.dp, pressedElevation = 1.dp),
        colors = CardDefaults.cardColors(containerColor = colors.creamSurface)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            /** left accent bar */
            Box(
                modifier =
                    Modifier.width(4.dp)
                        .height(40.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(
                            Brush.verticalGradient(
                                listOf(colors.orangeAccent, colors.brownPrimary)
                            )
                        )
            )
            Spacer(Modifier.width(14.dp))

            /** text content */
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = forum.name,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textDark,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                forum.description?.takeIf { it.isNotBlank() }?.let { description ->
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = description,
                        fontSize = 12.sp,
                        color = colors.brownPrimary.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            /** today count badge */
            val today = forum.todayCount ?: 0
            if (today > 0) {
                Spacer(Modifier.width(8.dp))
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.orangeAccent.copy(alpha = 0.18f)
                ) {
                    Text(
                        text = i18n("今日 {}", today),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.brownDeep
                    )
                }
            }
        }
    }
}

/** Loading Skeleton */
@Composable
private fun LoadingSkeleton() {
    val colors = YamiboTheme.colors
    val shimmerColor = colors.brownLight

    BoxWithConstraints(modifier = Modifier.fillMaxSize().centeredFeed()) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val shimmerAnim = rememberInfiniteTransition(label = "shimmer")
        val shimmerX = shimmerAnim.animateFloat(
            initialValue = -widthPx,
            targetValue = widthPx * 2f,
            animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
            label = "shimmer_x"
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize().background(colors.creamBackground),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            /** header placeholder */
            item {
                Box(
                    modifier =
                        Modifier.fillMaxWidth()
                            .height(72.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .shimmer(shimmerColor, shimmerX)
                )
            }

            /** category skeletons */
            items(4) {
                Column {
                    Box(
                        modifier =
                            Modifier.fillMaxWidth()
                                .height(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .shimmer(shimmerColor, shimmerX)
                    )
                    Spacer(Modifier.height(8.dp))
                    repeat(3) {
                        Box(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .height(60.dp)
                                    .padding(vertical = 3.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .shimmer(shimmerColor, shimmerX)
                        )
                    }
                }
            }
        }
    }
}

/** Error Content */
@Composable
private fun ErrorContent(message: String, onRetry: () -> Unit) {
    val colors = YamiboTheme.colors
    YamiboDetailedErrorContent(
        message = message,
        onRetry = onRetry,
        titleColor = colors.brownDeep,
        retryContentColor = Color.White,
        retryHorizontalPadding = 32.dp,
    )
}
