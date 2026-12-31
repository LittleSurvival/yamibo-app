package me.thenano.yamibo.yamibo_app.message

import YamiboIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.page.AnnouncementListPage
import io.github.littlesurvival.dto.page.Conversation
import io.github.littlesurvival.dto.page.PrivateMessageListPage
import io.github.littlesurvival.dto.page.UserSpaceNoticePage
import io.github.littlesurvival.dto.payload.DeleteConversationPayload
import io.github.littlesurvival.dto.value.AnnouncementId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboMainTabTopBar
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboScrollableTabRow
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBarIconAction
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.message.components.AnnouncementCard
import me.thenano.yamibo.yamibo_app.message.components.AnnouncementDialog
import me.thenano.yamibo.yamibo_app.message.components.MailboxDeleteDialog
import me.thenano.yamibo.yamibo_app.message.components.NewPrivateMessageDialog
import me.thenano.yamibo.yamibo_app.message.components.NoticeCard
import me.thenano.yamibo.yamibo_app.message.components.PrivateMessageCard
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.StatusBarScrollToTop
import me.thenano.yamibo.yamibo_app.repository.UserSpaceRepository
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.userspace.IUserSpaceScreen

enum class MessageCenterTab {
    PrivateMessages, Notices, Announcements;

    val title: String
        get() = when (this) {
            PrivateMessages -> i18n("我的消息")
            Notices -> i18n("我的提醒")
            Announcements -> i18n("信箱公告")
        }
}

private sealed interface MessageCenterState {
    data object Loading : MessageCenterState
    data class Success(val content: MessageCenterContent) : MessageCenterState
    data class Error(val message: String) : MessageCenterState
}

private sealed interface MessageCenterContent {
    data class PrivateMessages(val page: PrivateMessageListPage) : MessageCenterContent
    data class Notices(val page: UserSpaceNoticePage) : MessageCenterContent
    data class Announcements(val page: AnnouncementListPage) : MessageCenterContent
}

@Composable
fun MessageCenterScreen(
    initialTab: MessageCenterTab = MessageCenterTab.PrivateMessages,
    mainTabTopBar: Boolean = false,
    initialPage: Int = 1,
    composeOnOpen: Boolean = false,
    announcementId: AnnouncementId? = null,
    onPrivateMessageUnreadChange: (Boolean) -> Unit = {},
) {
    val accountRevision by UserStore.accountRevisions.collectAsState()
    val openingAccount = remember { accountRevision }
    key(accountRevision, initialTab, initialPage, composeOnOpen, announcementId) {
        MessageCenterBody(
            initialTab, mainTabTopBar, initialPage,
            composeOnOpen && accountRevision == openingAccount,
            announcementId.takeIf { accountRevision == openingAccount },
            onPrivateMessageUnreadChange,
        )
    }
}

@Composable
private fun MessageCenterBody(
    initialTab: MessageCenterTab,
    mainTabTopBar: Boolean,
    initialPage: Int,
    composeOnOpen: Boolean,
    announcementId: AnnouncementId?,
    onPrivateMessageUnreadChange: (Boolean) -> Unit,
) {
    val errorMessages = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    val userSpaceRepository = LocalUserSpaceRepository.current
    val authRepository = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val currentUser = authRepository.currentUser()?.user

    var selectedTab by remember { mutableStateOf(initialTab) }
    var currentPage by remember { mutableIntStateOf(initialPage) }
    var state by remember { mutableStateOf<MessageCenterState>(MessageCenterState.Loading) }
    var isRefreshing by remember { mutableStateOf(false) }
    var unreadMessages by remember(currentUser?.uid) { mutableStateOf(false) }
    var unreadNotices by remember(currentUser?.uid) { mutableStateOf(false) }
    var unreadAnnouncements by remember { mutableStateOf(false) }
    var composing by remember { mutableStateOf(composeOnOpen) }
    var announcement by remember { mutableStateOf(announcementId) }
    val canCompose = selectedTab == MessageCenterTab.PrivateMessages && currentUser != null

    suspend fun refreshUnreadTabs() {
        val unread = (userSpaceRepository.fetchUnread() as? YamiboResult.Success)?.value ?: return
        val shown = (state as? MessageCenterState.Success)?.content
        // A response started before a list was read must not restore the cleared badge.
        unreadMessages = (shown as? MessageCenterContent.PrivateMessages)?.page?.hasUnreadMessages() ?: unread.pm
        unreadNotices = shown !is MessageCenterContent.Notices && unread.notice
        onPrivateMessageUnreadChange(unreadMessages || unreadNotices || unreadAnnouncements)
    }

    suspend fun loadTab(tab: MessageCenterTab, page: Int, preferCache: Boolean = true) {
        if (preferCache) {
            cachedContent(userSpaceRepository, tab, page)?.let {
                if (tab != selectedTab) return
                currentPage = it.pageNumber()
                state = MessageCenterState.Success(it)
                return
            }
        }
        currentPage = page
        val result = fetchContent(userSpaceRepository, tab, page)
        if (tab != selectedTab) return
        state = when (result) {
            is YamiboResult.Success -> {
                val content = result.value
                currentPage = content.pageNumber()
                if (content is MessageCenterContent.PrivateMessages) {
                    content.page.hasUnreadMessages()?.let { unreadMessages = it }
                } else if (content is MessageCenterContent.Notices) {
                    unreadNotices = false
                } else if (content is MessageCenterContent.Announcements) {
                    unreadAnnouncements = content.page.unreadCount > 0 || content.page.announcements.any { it.isUnread }
                }
                onPrivateMessageUnreadChange(unreadMessages || unreadNotices || unreadAnnouncements)
                MessageCenterState.Success(content)
            }
            else -> MessageCenterState.Error(i18n(errorMessages.resolve(result)))
        }
    }

    LaunchedEffect(selectedTab, announcement) {
        // Opening a delivery marks it read. Fetch the list afterwards, including when the detail is on another page.
        if (announcement != null) return@LaunchedEffect
        launch { refreshUnreadTabs() }
        loadTab(selectedTab, currentPage, preferCache = false)
    }

    announcement?.let { id ->
        AnnouncementDialog(id, onDismiss = { announcement = null })
    }

    if (composing && currentUser != null) {
        NewPrivateMessageDialog(
            self = currentUser.uid,
            onDismiss = { composing = false },
            onSent = { uid, name ->
                composing = false
                navigator.navigate(IPrivateMessageScreen(uid, name))
            },
        )
    }
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.creamBackground,
        topBar = {
            if (mainTabTopBar) {
                MessageCenterMainTopBar(
                    title = i18n("我的消息"),
                    profile = currentUser,
                    onCompose = if (canCompose) ({ composing = true }) else null,
                    onSpaceClick = {
                        navigator.navigate(IUserSpaceScreen(currentUser?.uid, currentUser?.name))
                    },
                )
            } else {
                MessageCenterTopBar(
                    title = selectedTab.title,
                    showEdit = canCompose,
                    onBack = { navigator.pop() },
                    onEdit = { composing = true },
                )
            }
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(colors.creamBackground),
        ) {
            MessageCenterTabRow(
                selectedTab = selectedTab,
                unreadMessages = unreadMessages,
                unreadNotices = unreadNotices,
                unreadAnnouncements = unreadAnnouncements,
                onSelect = { tab ->
                    if (tab != selectedTab) {
                        selectedTab = tab
                        currentPage = 1
                        isRefreshing = false
                        state = MessageCenterState.Loading
                    }
                },
            )
            Box(modifier = Modifier.fillMaxSize()) {
                when (val current = state) {
                    MessageCenterState.Loading -> YamiboLoadingContent()
                    is MessageCenterState.Error -> YamiboErrorContent(
                        message = current.message,
                        onRetry = {
                            state = MessageCenterState.Loading
                            scope.launch { loadTab(selectedTab, currentPage, preferCache = false) }
                        },
                    )
                    is MessageCenterState.Success -> PullToRefreshBox(
                        isRefreshing = isRefreshing,
                        onRefresh = {
                            isRefreshing = true
                            val tab = selectedTab
                            val page = currentPage
                            scope.launch {
                                launch { refreshUnreadTabs() }
                                try {
                                    loadTab(tab, page, preferCache = false)
                                } finally {
                                    if (selectedTab == tab) isRefreshing = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        MessageCenterMainContent(
                            content = current.content,
                            selectedTab = selectedTab,
                            onPageChange = { page ->
                                state = MessageCenterState.Loading
                                scope.launch { loadTab(selectedTab, page) }
                            },
                            onUserClick = { user -> navigator.navigate(IUserSpaceScreen(user.uid, user.name)) },
                            onNoticeUserClick = { userId -> navigator.navigate(IUserSpaceScreen(userId)) },
                            onOpenPrivateMessage = { navigator.navigate(it) },
                            onMailboxChanged = { target ->
                                val tab = selectedTab
                                state = MessageCenterState.Loading
                                scope.launch {
                                    loadTab(tab, target, preferCache = false)
                                    refreshUnreadTabs()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageCenterMainTopBar(
    title: String,
    profile: User?,
    onCompose: (() -> Unit)?,
    onSpaceClick: () -> Unit,
) {
    val colors = YamiboTheme.colors
    YamiboMainTabTopBar(title = title) {
        if (onCompose != null) YamiboTopBarIconAction(YamiboIcons.EditOrSign, i18n("發消息"), onCompose)
        Surface(onClick = onSpaceClick, shape = RoundedCornerShape(18.dp), color = Color.Transparent) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                UserAvatar(profile?.avatarUrl, size = 28)
                Text(
                    text = i18n("我的空間"),
                    color = colors.brownDeep,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun MessageCenterTopBar(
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
            YamiboTopBarIconAction(YamiboIcons.EditOrSign, i18n("發消息"), onEdit)
        }
    }
}

@Composable
private fun MessageCenterTabRow(
    selectedTab: MessageCenterTab,
    unreadMessages: Boolean,
    unreadNotices: Boolean,
    unreadAnnouncements: Boolean,
    onSelect: (MessageCenterTab) -> Unit,
) {
    val colors = YamiboTheme.colors
    val tabs = remember { MessageCenterTab.entries }
    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
    YamiboScrollableTabRow(selectedIndex = selectedIndex) {
        tabs.forEach { tab ->
            Tab(
                selected = tab == selectedTab,
                onClick = { onSelect(tab) },
                text = {
                    BadgedBox(badge = {
                        val unread = when (tab) {
                            MessageCenterTab.PrivateMessages -> unreadMessages
                            MessageCenterTab.Notices -> unreadNotices
                            MessageCenterTab.Announcements -> unreadAnnouncements
                        }
                        if (unread) Badge(containerColor = colors.redAccent, contentColor = colors.textOnDeepHigh)
                    }) {
                        Text(
                            text = tab.title,
                            color = colors.textOnSurface,
                            fontSize = 14.sp,
                            maxLines = 1,
                        )
                    }
                },
            )
        }
    }
}

private suspend fun fetchContent(
    repository: UserSpaceRepository,
    tab: MessageCenterTab,
    page: Int,
): YamiboResult<MessageCenterContent> = when (tab) {
    MessageCenterTab.PrivateMessages -> repository.fetchPrivateMessages(page).mapSuccess { MessageCenterContent.PrivateMessages(it) }
    MessageCenterTab.Notices -> repository.fetchNotices(page).mapSuccess { MessageCenterContent.Notices(it) }
    MessageCenterTab.Announcements -> repository.fetchAnnouncements(page).mapSuccess { MessageCenterContent.Announcements(it) }
}

private fun cachedContent(
    repository: UserSpaceRepository,
    tab: MessageCenterTab,
    page: Int,
): MessageCenterContent? = when (tab) {
    MessageCenterTab.PrivateMessages -> repository.getCachedPrivateMessages(page)?.let { MessageCenterContent.PrivateMessages(it) }
    MessageCenterTab.Notices -> repository.getCachedNotices(page)?.let { MessageCenterContent.Notices(it) }
    MessageCenterTab.Announcements -> null
}

private fun MessageCenterContent.pageNumber(): Int = when (this) {
    is MessageCenterContent.PrivateMessages -> page.pagination.page
    is MessageCenterContent.Notices -> page.pagination.page
    is MessageCenterContent.Announcements -> page.pagination.page
}

private fun PrivateMessageListPage.hasUnreadMessages(): Boolean? =
    if (conversations.any { it.unreadCount > 0 }) true else unreadCount?.let { it > 0 }

@Composable
private fun MessageCenterMainContent(
    content: MessageCenterContent,
    selectedTab: MessageCenterTab,
    onPageChange: (Int) -> Unit,
    onUserClick: (User) -> Unit,
    onNoticeUserClick: (UserId) -> Unit,
    onOpenPrivateMessage: (IPrivateMessageScreen) -> Unit,
    onMailboxChanged: (Int) -> Unit,
) {
    val listState = rememberLazyListState()
    var deleting by remember(content) { mutableStateOf<Conversation?>(null) }
    deleting?.let { conversation ->
        MailboxDeleteDialog(
            title = i18n("刪除與 {} 的整段對話", conversation.target.name),
            onDismiss = { deleting = null },
            onDeleted = {
                deleting = null
                val rows = (content as MessageCenterContent.PrivateMessages).page.conversations
                onMailboxChanged((content.pageNumber() - if (rows.size == 1) 1 else 0).coerceAtLeast(1))
            },
            payload = { DeleteConversationPayload(it, conversation.plid, conversation.target.uid) },
        )
    }
    StatusBarScrollToTop { listState.scrollToItem(0) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        when (content) {
            is MessageCenterContent.PrivateMessages -> {
                if (content.page.conversations.isEmpty()) item { MessageCenterEmptyListMessage(emptyMessage(selectedTab)) }
                items(content.page.conversations, key = { "${it.target.uid.value}_${it.plid.value}" }) { message ->
                    val destination = message.messageScreen()
                    PrivateMessageCard(
                        message,
                        onUserClick = destination?.toUser?.let { { onUserClick(message.target) } },
                        onAction = destination?.let { { onOpenPrivateMessage(it) } },
                        onDelete = destination?.directPlid?.let { { deleting = message } },
                    )
                }
                item { YamiboPageNavigation(pageNav = content.page.pagination, onPageChange = onPageChange) }
            }
            is MessageCenterContent.Announcements -> {
                val page = content.page
                if (page.announcements.isEmpty()) item { MessageCenterEmptyListMessage(emptyMessage(selectedTab)) }
                items(page.announcements, key = { it.announcementId.value }) { item ->
                    AnnouncementCard(item, onUserClick) { removed ->
                        val back = removed && page.announcements.size == 1
                        onMailboxChanged((page.pagination.page - if (back) 1 else 0).coerceAtLeast(1))
                    }
                }
                item { YamiboPageNavigation(pageNav = page.pagination, onPageChange = onPageChange) }
            }
            is MessageCenterContent.Notices -> {
                if (content.page.notices.isEmpty()) item { MessageCenterEmptyListMessage(emptyMessage(selectedTab)) }
                items(content.page.notices, key = { it.noticeId.value }) { notice ->
                    NoticeCard(
                        notice,
                        onUserClick = onNoticeUserClick,
                    )
                }
                item { YamiboPageNavigation(pageNav = content.page.pagination, onPageChange = onPageChange) }
            }
        }
    }
}

@Composable
private fun MessageCenterEmptyListMessage(message: String) {
    YamiboEmptyContent(message = message, modifier = Modifier.padding(horizontal = 24.dp, vertical = 80.dp))
}

private fun emptyMessage(tab: MessageCenterTab): String = when (tab) {
    MessageCenterTab.PrivateMessages -> i18n("沒有找到消息")
    MessageCenterTab.Notices -> i18n("沒有找到提醒")
    MessageCenterTab.Announcements -> i18n("沒有信箱公告")
}
