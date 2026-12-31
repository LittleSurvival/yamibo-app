package me.thenano.yamibo.yamibo_app.userspace

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.BlogSummary
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.value.PostId
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.forum.components.ThreadCard
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.message.MessageCenterTab
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkTarget
import me.thenano.yamibo.yamibo_app.userspace.blog.components.BlogCard
import me.thenano.yamibo.yamibo_app.userspace.components.FriendCard
import me.thenano.yamibo.yamibo_app.userspace.components.FriendRequestCard
import me.thenano.yamibo.yamibo_app.userspace.components.ReplyGroupCard

@Composable
internal fun UserSpaceSectionContent(
    content: UserSpaceScreenContent,
    isSelf: Boolean,
    selectedTab: UserSpaceSubPage,
    onNavigateSection: (UserSpaceSection, UserSpaceSubPage) -> Unit,
    onOpenMessageCenter: (MessageCenterTab) -> Unit,
    onOpenDialog: (InAppLinkTarget.SpaceDialog) -> Unit,
    onChanged: () -> Unit,
    onPageChange: (Int) -> Unit,
    onThreadClick: (ThreadSummary) -> Unit,
    onUserClick: (User) -> Unit,
    onOpenPrivateMessage: (User) -> Unit,
    onBlogClick: (BlogSummary) -> Unit,
    onReplyQuoteClick: (ThreadSummary, PostId) -> Unit,
    onOpenWebView: (String, String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        when (content) {
            is UserSpaceScreenContent.Profile -> {
                item {
                    UserSpaceProfileHeader(
                        profile = content.page,
                        isSelf = isSelf,
                        onNavigateSection = onNavigateSection,
                        onOpenMessageCenter = { onOpenMessageCenter(MessageCenterTab.PrivateMessages) },
                        onOpenPrivateMessage = { onOpenPrivateMessage(content.page.user) },
                        onOpenDialog = onOpenDialog,
                        onChanged = onChanged,
                        onOpenWebView = onOpenWebView,
                    )
                }
            }
            is UserSpaceScreenContent.Threads -> {
                if (content.page.threads.isEmpty()) item { UserSpaceEmptyListMessage(emptyMessage(selectedTab, isSelf)) }
                items(content.page.threads, key = { it.tid.value }) { thread ->
                    ThreadCard(thread = thread, onClick = { onThreadClick(thread) }, onAuthorClick = onUserClick)
                }
                item { YamiboPageNavigation(pageNav = content.page.pagination, onPageChange = onPageChange) }
            }
            is UserSpaceScreenContent.Replies -> {
                if (content.page.replies.isEmpty()) item { UserSpaceEmptyListMessage(emptyMessage(selectedTab, isSelf)) }
                items(content.page.replies, key = { it.thread.tid.value }) { reply ->
                    ReplyGroupCard(reply, onThreadClick = onThreadClick, onQuoteClick = onReplyQuoteClick)
                }
                item { YamiboPageNavigation(pageNav = content.page.pagination, onPageChange = onPageChange) }
            }
            is UserSpaceScreenContent.Blogs -> {
                if (content.page.blogs.isEmpty()) item { UserSpaceEmptyListMessage(emptyMessage(selectedTab, isSelf)) }
                items(content.page.blogs, key = { it.blogId.value }) { blog ->
                    BlogCard(
                        blog = blog,
                        onClick = { onBlogClick(blog) },
                        onUserClick = onUserClick,
                    )
                }
                item { YamiboPageNavigation(pageNav = content.page.pagination, onPageChange = onPageChange) }
            }
            is UserSpaceScreenContent.FriendRequests -> {
                val page = content.page
                if (page.requests.isNotEmpty() && page.friendGroups.isNotEmpty()) item {
                    Text(
                        i18n("可選分組　{}", page.friendGroups.joinToString("、") { it.name }),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        color = YamiboTheme.colors.textDark,
                        fontSize = 12.sp,
                    )
                }
                if (page.requests.isEmpty()) item { UserSpaceEmptyListMessage(emptyMessage(selectedTab, isSelf)) }
                items(page.requests, key = { it.user.uid.value }) { request ->
                    FriendRequestCard(request, page, onUserClick = { onUserClick(request.user) }, onChanged = onChanged)
                }
                item { YamiboPageNavigation(pageNav = page.pagination, onPageChange = onPageChange) }
            }
            is UserSpaceScreenContent.Friends -> {
                if (content.page.users.isEmpty()) item { UserSpaceEmptyListMessage(emptyMessage(selectedTab, isSelf)) }
                items(content.page.users, key = { it.user.uid.value }) { item ->
                    FriendCard(
                        item = item,
                        page = content.page,
                        onChanged = onChanged,
                        onUserClick = { onUserClick(item.user) },
                        onMessageClick = if (item.canMessage && item.user.uid.value > 0 &&
                            item.user.uid != content.page.viewer.uid && selectedTab != UserSpaceSubPage.Blacklist
                        ) {
                            { onOpenPrivateMessage(item.user) }
                        } else null,
                    )
                }
                item { YamiboPageNavigation(pageNav = content.page.pagination, onPageChange = onPageChange) }
            }
        }
    }
}

@Composable
private fun UserSpaceEmptyListMessage(message: String) {
    YamiboEmptyContent(message = message, modifier = Modifier.padding(horizontal = 24.dp, vertical = 80.dp))
}

private fun emptyMessage(tab: UserSpaceSubPage, isSelf: Boolean): String = when (tab) {
    UserSpaceSubPage.Profile -> ""
    UserSpaceSubPage.Threads -> if (isSelf) i18n("沒有找到主題") else i18n("沒有找到Ta的主題")
    UserSpaceSubPage.Replies -> if (isSelf) i18n("沒有找到回復") else i18n("沒有找到Ta的回復")
    UserSpaceSubPage.MyBlogs -> if (isSelf) i18n("沒有找到日志") else i18n("沒有找到Ta的日志")
    UserSpaceSubPage.FriendBlogs -> i18n("沒有找到好友的日志")
    UserSpaceSubPage.ViewAllBlogs -> i18n("沒有找到日志")
    UserSpaceSubPage.Friends -> i18n("沒有找到好友")
    UserSpaceSubPage.FriendRequests -> i18n("沒有待處理的好友申請")
    UserSpaceSubPage.Blacklist -> i18n("黑名單為空")
    UserSpaceSubPage.Online -> i18n("沒有找到在線成員")
    UserSpaceSubPage.Visitors -> i18n("沒有找到訪客")
    UserSpaceSubPage.Traces -> i18n("沒有找到足跡")
}
