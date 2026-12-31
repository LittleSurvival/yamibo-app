package me.thenano.yamibo.yamibo_app.userspace

import YamiboIcons
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.page.FriendRequestPage
import io.github.littlesurvival.dto.page.ProfilePage
import io.github.littlesurvival.dto.page.UserSpaceBlogPage
import io.github.littlesurvival.dto.page.UserSpaceFriendPage
import io.github.littlesurvival.dto.page.UserSpaceThreadPage
import io.github.littlesurvival.dto.query.BlogOrder
import io.github.littlesurvival.dto.query.FriendView
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboMainTabTopBar
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboScrollableTabRow
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBarIconAction
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.forum.rememberForumThreadOpener
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.message.IMessageCenterScreen
import me.thenano.yamibo.yamibo_app.message.IPrivateMessageScreen
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.repository.UserSpaceRepository
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkTarget
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.SpaceTab
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen
import me.thenano.yamibo.yamibo_app.userspace.blog.IBlogManagerScreen
import me.thenano.yamibo.yamibo_app.userspace.blog.IBlogReaderScreen
import me.thenano.yamibo.yamibo_app.userspace.components.UserSpaceDialog
import me.thenano.yamibo.yamibo_app.webview.action.IActionWebView

typealias UserSpaceSubPage = SpaceTab

private fun UserSpaceSubPage.title(isSelf: Boolean) = when (this) {
    UserSpaceSubPage.Profile -> if (isSelf) i18n("我的資料") else i18n("Ta的資料")
    UserSpaceSubPage.Threads -> if (isSelf) i18n("我的主題") else i18n("Ta的主題")
    UserSpaceSubPage.Replies -> if (isSelf) i18n("我的回覆") else i18n("Ta的回覆")
    UserSpaceSubPage.MyBlogs -> if (isSelf) i18n("我的日志") else i18n("Ta的日志")
    UserSpaceSubPage.FriendBlogs -> i18n("好友的日志")
    UserSpaceSubPage.ViewAllBlogs -> i18n("隨便看看")
    UserSpaceSubPage.Friends -> i18n("我的好友")
    UserSpaceSubPage.FriendRequests -> i18n("好友申請")
    UserSpaceSubPage.Blacklist -> i18n("黑名單")
    UserSpaceSubPage.Online -> i18n("在線成員")
    UserSpaceSubPage.Visitors -> i18n("我的訪客")
    UserSpaceSubPage.Traces -> i18n("我的足跡")
}

enum class UserSpaceSection {
    Space,
    Threads,
    Blogs,
    Friends,
}

private sealed interface UserSpaceState {
    data object Loading : UserSpaceState
    data class Success(val content: UserSpaceScreenContent) : UserSpaceState
    data class Error(val message: String) : UserSpaceState
}

internal sealed interface UserSpaceScreenContent {
    data class Profile(val page: ProfilePage) : UserSpaceScreenContent
    data class Threads(val page: UserSpaceThreadPage) : UserSpaceScreenContent
    data class Replies(val page: UserSpaceThreadPage) : UserSpaceScreenContent
    data class Blogs(val page: UserSpaceBlogPage) : UserSpaceScreenContent
    data class Friends(val page: UserSpaceFriendPage) : UserSpaceScreenContent
    data class FriendRequests(val page: FriendRequestPage) : UserSpaceScreenContent
}

private fun BlogOrder.title() = when (this) {
    BlogOrder.Latest -> i18n("最新發表的日志")
    BlogOrder.Hot -> i18n("推薦閱讀的日志")
}

@Composable
fun UserSpaceScreen(
    userId: UserId? = null,
    titleHint: String? = null,
    group: UserSpaceSection = UserSpaceSection.Space,
    initialTab: UserSpaceSubPage = UserSpaceSubPage.Profile,
    mainTabTopBar: Boolean = false,
    initialPage: Int = 1,
    initialBlogOrder: BlogOrder = BlogOrder.Latest,
    initialDialog: InAppLinkTarget.SpaceDialog? = null,
) {
    val accountRevision by UserStore.accountRevisions.collectAsState()
    val openingAccount = remember { accountRevision }
    key(accountRevision, userId, group, initialTab, initialPage, initialBlogOrder, initialDialog) {
        UserSpaceContent(
            userId, titleHint, group, initialTab, mainTabTopBar, initialPage, initialBlogOrder,
            initialDialog.takeIf { accountRevision == openingAccount },
        )
    }
}

@Composable
private fun UserSpaceContent(
    userId: UserId?,
    titleHint: String?,
    group: UserSpaceSection,
    initialTab: UserSpaceSubPage,
    mainTabTopBar: Boolean,
    initialPage: Int,
    initialBlogOrder: BlogOrder,
    initialDialog: InAppLinkTarget.SpaceDialog?,
) {
    val errorMessages = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    val repository = LocalUserSpaceRepository.current
    val authRepository = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val threadOpener = rememberForumThreadOpener()
    val scope = rememberCoroutineScope()
    val currentUser = authRepository.currentUser()
    val isSelf = userId == null || currentUser?.user?.uid?.value == userId.value
    val tabs = remember(isSelf, group) { tabsFor(group, isSelf) }

    var selectedTab by remember(userId, group, initialTab) {
        mutableStateOf(if (initialTab in tabs) initialTab else tabs.first())
    }
    var currentPage by remember { mutableIntStateOf(initialPage) }
    var state by remember { mutableStateOf<UserSpaceState>(UserSpaceState.Loading) }
    var profile by remember { mutableStateOf(repository.getCachedProfile(userId)) }
    var isRefreshing by remember { mutableStateOf(false) }
    var viewAllBlogFilter by remember { mutableStateOf(initialBlogOrder) }
    var dialog by remember { mutableStateOf(initialDialog) }

    suspend fun loadTab(tab: UserSpaceSubPage, page: Int, preferCache: Boolean = true) {
        val filter = viewAllBlogFilter
        if (preferCache) {
            cachedContent(repository, userId, tab, page, filter)?.let {
                if (it is UserSpaceScreenContent.Profile) profile = it.page
                currentPage = it.pageNumber() ?: page
                state = UserSpaceState.Success(it)
                return
            }
        }

        currentPage = page
        val result = fetchContent(repository, userId, tab, page, filter)
        if (selectedTab != tab || viewAllBlogFilter != filter) return
        state = when (result) {
            is YamiboResult.Success -> {
                val content = result.value
                if (content is UserSpaceScreenContent.Profile) profile = content.page
                currentPage = content.pageNumber() ?: page
                UserSpaceState.Success(content)
            }
            else -> UserSpaceState.Error(i18n(errorMessages.resolve(result)))
        }
    }

    LaunchedEffect(userId) {
        if (profile == null && !isSelf && titleHint == null && selectedTab != UserSpaceSubPage.Profile) {
            when (val result = repository.fetchProfile(userId)) {
                is YamiboResult.Success -> profile = result.value
                else -> Unit
            }
        }
    }

    fun reload() {
        val tab = selectedTab
        val page = currentPage
        state = UserSpaceState.Loading
        scope.launch { loadTab(tab, page, preferCache = false) }
    }

    LaunchedEffect(userId, group, selectedTab, viewAllBlogFilter) {
        state = UserSpaceState.Loading
        loadTab(selectedTab, currentPage, preferCache = dialog == null)
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.creamBackground,
        topBar = {
            if (mainTabTopBar) {
                UserSpaceMainTopBar(
                    title = group.mainTitle(),
                    profile = currentUser,
                    onSpaceClick = {
                        navigator.navigate(IUserSpaceScreen(currentUser?.user?.uid, currentUser?.user?.name))
                    },
                )
            } else {
                UserSpaceTopBar(
                    title = topBarTitle(profile, titleHint, group, selectedTab, isSelf),
                    showEdit = isSelf && group == UserSpaceSection.Blogs,
                    onBack = { navigator.pop() },
                    onEdit = {
                        navigator.navigate(IBlogManagerScreen())
                    }
                )
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(colors.creamBackground)
        ) {
            if (tabs.size > 1) {
                UserSpaceSubPageRow(
                    tabs = tabs,
                    selectedTab = selectedTab,
                    isSelf = isSelf,
                    onSelect = {
                        if (selectedTab != it) {
                            dialog = null
                            currentPage = 1
                            selectedTab = it
                        }
                    }
                )
            }
            if (selectedTab == UserSpaceSubPage.ViewAllBlogs) {
                UserSpaceViewAllBlogFilterRow(
                    selected = viewAllBlogFilter,
                    onSelect = {
                        if (viewAllBlogFilter != it) {
                            currentPage = 1
                            viewAllBlogFilter = it
                        }
                    },
                )
            }

            Box(modifier = Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = state,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "userspace_state",
                ) { current ->
                    when (current) {
                        UserSpaceState.Loading -> UserSpaceLoadingContent()
                        is UserSpaceState.Error -> UserSpaceErrorContent(
                            message = current.message,
                            onRetry = {
                                state = UserSpaceState.Loading
                                scope.launch { loadTab(selectedTab, currentPage, preferCache = false) }
                            }
                        )
                        is UserSpaceState.Success -> PullToRefreshBox(
                            isRefreshing = isRefreshing,
                            onRefresh = {
                                isRefreshing = true
                                scope.launch {
                                    loadTab(selectedTab, currentPage, preferCache = false)
                                    isRefreshing = false
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            UserSpaceSectionContent(
                                content = current.content,
                                isSelf = isSelf,
                                selectedTab = selectedTab,
                                onNavigateSection = { targetGroup, targetTab ->
                                    navigator.navigate(
                                        IUserSpaceScreen(
                                            userId = userId,
                                            titleHint = profile?.user?.name ?: titleHint,
                                            group = targetGroup,
                                            initialTab = targetTab,
                                        )
                                    )
                                },
                                onOpenMessageCenter = { tab ->
                                    navigator.navigate(IMessageCenterScreen(initialTab = tab))
                                },
                                onOpenDialog = { dialog = it },
                                onChanged = ::reload,
                                onPageChange = { page ->
                                    state = UserSpaceState.Loading
                                    scope.launch { loadTab(selectedTab, page) }
                                },
                                onThreadClick = { thread -> threadOpener.open(thread.tid, thread.title, summary = thread) },
                                onUserClick = { user -> navigator.navigate(IUserSpaceScreen(user.uid, user.name)) },
                                onOpenPrivateMessage = { user -> navigator.navigate(IPrivateMessageScreen(user.uid, user.name)) },
                                onBlogClick = { blog ->
                                    navigator.navigate(
                                        IBlogReaderScreen(
                                            blogId = blog.blogId,
                                            userId = blog.author.uid,
                                            titleHint = blog.title,
                                        )
                                    )
                                },
                                onReplyQuoteClick = { thread, postId ->
                                    // Replies are in the full thread, including on boards that default to manga or novels.
                                    navigator.navigate(IThreadReaderScreen(thread.tid, thread.title, targetPid = postId))
                                },
                                onOpenWebView = { title, url ->
                                    navigator.navigate(
                                        IActionWebView(
                                            title = title,
                                            initialUrl = normalizeYamiboUrl(url),
                                            successCondition = { false },
                                        )
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    val content = (state as? UserSpaceState.Success)?.content
    if (content != null) dialog?.let { target ->
        UserSpaceDialog(
            target, content, isSelf,
            onDismiss = { dialog = null },
            onChanged = {
                dialog = null
                reload()
            },
        )
    }
}

private fun tabsFor(group: UserSpaceSection, isSelf: Boolean): List<UserSpaceSubPage> = when (group) {
    UserSpaceSection.Space -> listOf(UserSpaceSubPage.Profile)
    UserSpaceSection.Threads -> listOf(UserSpaceSubPage.Threads, UserSpaceSubPage.Replies)
    UserSpaceSection.Blogs -> if (isSelf) {
        listOf(UserSpaceSubPage.FriendBlogs, UserSpaceSubPage.MyBlogs, UserSpaceSubPage.ViewAllBlogs)
    } else {
        listOf(UserSpaceSubPage.MyBlogs)
    }
    UserSpaceSection.Friends -> listOf(
        UserSpaceSubPage.Friends,
        UserSpaceSubPage.FriendRequests,
        UserSpaceSubPage.Blacklist,
        UserSpaceSubPage.Online,
        UserSpaceSubPage.Visitors,
        UserSpaceSubPage.Traces,
    )
}

private fun UserSpaceSection.mainTitle(): String = when (this) {
    UserSpaceSection.Space -> i18n("我的資料")
    UserSpaceSection.Threads -> i18n("我的主題")
    UserSpaceSection.Blogs -> i18n("我的日志")
    UserSpaceSection.Friends -> i18n("我的好友")
}

@Composable
private fun UserSpaceViewAllBlogFilterRow(
    selected: BlogOrder,
    onSelect: (BlogOrder) -> Unit,
) {
    val colors = YamiboTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.creamSurface)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BlogOrder.entries.forEach { filter ->
            YamiboActionChip(text = filter.title(), selected = filter == selected, onClick = { onSelect(filter) })
        }
    }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.45f))
}

@Composable
private fun UserSpaceTopBar(
    title: String,
    showEdit: Boolean,
    onBack: () -> Unit,
    onEdit: () -> Unit,
) {
    YamiboTopBar(
        title = title,
        applyStatusPadding = true,
        onBack = onBack,
    ) {
        if (showEdit) {
            YamiboTopBarIconAction(YamiboIcons.EditOrSign, i18n("編輯"), onEdit)
        }
    }
}

@Composable
private fun UserSpaceMainTopBar(
    title: String,
    profile: ProfilePage?,
    onSpaceClick: () -> Unit,
) {
    val colors = YamiboTheme.colors
    YamiboMainTabTopBar(
        title = title,
    ) {
        Surface(onClick = onSpaceClick, shape = RoundedCornerShape(18.dp), color = Color.Transparent) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                UserAvatar(profile?.user?.avatarUrl, size = 28)
                Text(
                    text = i18n("我的空間"),
                    color = colors.textOnBackground,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun UserSpaceSubPageRow(
    tabs: List<UserSpaceSubPage>,
    selectedTab: UserSpaceSubPage,
    isSelf: Boolean,
    onSelect: (UserSpaceSubPage) -> Unit,
) {
    val colors = YamiboTheme.colors
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    YamiboScrollableTabRow(
        selectedIndex = selectedIndex,
    ) {
        tabs.forEach { tab ->
            Tab(
                selected = tab == selectedTab,
                onClick = { onSelect(tab) },
                text = {
                    Text(
                        text = tab.title(isSelf),
                        color = colors.textOnSurface,
                        fontSize = 14.sp,
                        maxLines = 1,
                    )
                }
            )
        }
    }
}

@Composable
private fun UserSpaceLoadingContent() {
    YamiboLoadingContent()
}

@Composable
private fun UserSpaceErrorContent(message: String, onRetry: () -> Unit) {
    YamiboErrorContent(message = message, onRetry = onRetry)
}

private suspend fun fetchContent(
    repository: UserSpaceRepository,
    userId: UserId?,
    tab: UserSpaceSubPage,
    page: Int,
    viewAllType: BlogOrder,
): YamiboResult<UserSpaceScreenContent> {
    return when (tab) {
        UserSpaceSubPage.Profile -> repository.fetchProfile(userId).mapSuccess { UserSpaceScreenContent.Profile(it) }
        UserSpaceSubPage.Threads -> repository.fetchThreads(userId, page).mapSuccess { UserSpaceScreenContent.Threads(it) }
        UserSpaceSubPage.Replies -> repository.fetchReplies(userId, page).mapSuccess { UserSpaceScreenContent.Replies(it) }
        UserSpaceSubPage.MyBlogs -> repository.fetchMyBlogs(userId, page).mapSuccess { UserSpaceScreenContent.Blogs(it) }
        UserSpaceSubPage.FriendBlogs -> repository.fetchFriendBlogs(page).mapSuccess { UserSpaceScreenContent.Blogs(it) }
        UserSpaceSubPage.ViewAllBlogs -> repository.fetchViewAllBlogs(viewAllType, page).mapSuccess { UserSpaceScreenContent.Blogs(it) }
        UserSpaceSubPage.Friends -> repository.fetchFriends(FriendView.Friends, page).mapSuccess { UserSpaceScreenContent.Friends(it) }
        UserSpaceSubPage.FriendRequests -> repository.fetchFriendRequests(page).mapSuccess { UserSpaceScreenContent.FriendRequests(it) }
        UserSpaceSubPage.Blacklist -> repository.fetchFriends(FriendView.Blacklist, page).mapSuccess { UserSpaceScreenContent.Friends(it) }
        UserSpaceSubPage.Online -> repository.fetchFriends(FriendView.Online, page).mapSuccess { UserSpaceScreenContent.Friends(it) }
        UserSpaceSubPage.Visitors -> repository.fetchFriends(FriendView.Visitors, page).mapSuccess { UserSpaceScreenContent.Friends(it) }
        UserSpaceSubPage.Traces -> repository.fetchFriends(FriendView.Visited, page).mapSuccess { UserSpaceScreenContent.Friends(it) }
    }
}

private fun cachedContent(
    repository: UserSpaceRepository,
    userId: UserId?,
    tab: UserSpaceSubPage,
    page: Int,
    viewAllType: BlogOrder,
): UserSpaceScreenContent? {
    return when (tab) {
        UserSpaceSubPage.Profile -> repository.getCachedProfile(userId)?.let { UserSpaceScreenContent.Profile(it) }
        UserSpaceSubPage.Threads -> repository.getCachedThreads(userId, page)?.let { UserSpaceScreenContent.Threads(it) }
        UserSpaceSubPage.Replies -> repository.getCachedReplies(userId, page)?.let { UserSpaceScreenContent.Replies(it) }
        UserSpaceSubPage.MyBlogs -> repository.getCachedMyBlogs(userId, page)?.let { UserSpaceScreenContent.Blogs(it) }
        UserSpaceSubPage.FriendBlogs -> repository.getCachedFriendBlogs(page)?.let { UserSpaceScreenContent.Blogs(it) }
        UserSpaceSubPage.ViewAllBlogs -> repository.getCachedViewAllBlogs(viewAllType, page)?.let { UserSpaceScreenContent.Blogs(it) }
        // Management forms carry session-only credentials and need the current relationship.
        UserSpaceSubPage.Friends, UserSpaceSubPage.FriendRequests, UserSpaceSubPage.Blacklist -> null
        UserSpaceSubPage.Online -> repository.getCachedFriends(FriendView.Online, page)?.let { UserSpaceScreenContent.Friends(it) }
        UserSpaceSubPage.Visitors -> repository.getCachedFriends(FriendView.Visitors, page)?.let { UserSpaceScreenContent.Friends(it) }
        UserSpaceSubPage.Traces -> repository.getCachedFriends(FriendView.Visited, page)?.let { UserSpaceScreenContent.Friends(it) }
    }
}

private fun UserSpaceScreenContent.pageNumber(): Int? = when (this) {
    is UserSpaceScreenContent.Profile -> null
    is UserSpaceScreenContent.Threads -> page.pagination.page
    is UserSpaceScreenContent.Replies -> page.pagination.page
    is UserSpaceScreenContent.Blogs -> page.pagination.page
    is UserSpaceScreenContent.Friends -> page.pagination.page
    is UserSpaceScreenContent.FriendRequests -> page.pagination.page
}

private fun topBarTitle(
    profile: ProfilePage?,
    titleHint: String?,
    group: UserSpaceSection,
    tab: UserSpaceSubPage,
    isSelf: Boolean,
): String {
    val name = profile?.user?.name ?: titleHint ?: i18n("用戶")
    return when (group) {
        UserSpaceSection.Space -> if (isSelf) i18n("我的資料") else i18n("{}的資料", name)
        UserSpaceSection.Threads -> when {
            isSelf -> tab.title(true)
            tab == UserSpaceSubPage.Replies -> i18n("{} - Ta的回覆", name)
            else -> i18n("{} - Ta的主題", name)
        }
        UserSpaceSection.Blogs -> if (isSelf) tab.title(true) else i18n("{} - Ta的日志", name)
        UserSpaceSection.Friends -> tab.title(isSelf)
    }
}
