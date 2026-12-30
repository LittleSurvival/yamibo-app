package me.thenano.yamibo.yamibo_app.repository.rest

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.PrivateMessageId
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.rest.home.space.friend.FriendView
import io.github.littlesurvival.rest.model.FriendResponse
import io.github.littlesurvival.rest.model.NoticeResponse
import io.github.littlesurvival.rest.model.PrivateMessageResponse
import io.github.littlesurvival.rest.model.ProfileResponse
import io.github.littlesurvival.rest.model.SpaceThreadResponse
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.model.YamiboRoute.UserSpace.FriendPageType
import me.thenano.yamibo.yamibo_app.model.page.NoticeItem
import me.thenano.yamibo.yamibo_app.model.page.NoticeType
import me.thenano.yamibo.yamibo_app.model.page.PrivateMessage
import me.thenano.yamibo.yamibo_app.model.page.PrivateMessageItem
import me.thenano.yamibo.yamibo_app.model.page.PrivateMessagePage
import me.thenano.yamibo.yamibo_app.model.page.PrivateMessageType
import me.thenano.yamibo.yamibo_app.model.page.ProfilePage
import me.thenano.yamibo.yamibo_app.model.page.ReplyItem
import me.thenano.yamibo.yamibo_app.model.page.ReplyPostItems
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceFriendItem
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceFriendPage
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceNoticePage
import me.thenano.yamibo.yamibo_app.model.page.UserSpacePrivateMessagePage
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceThreadReplyPage

/** Only the signed-in profile needs a form hash. The profile endpoint deliberately omits it. */
internal suspend fun YamiboClient.loadProfile(userId: UserId? = null): YamiboResult<ProfilePage> {
    if (userId != null && userId.value <= 0) return YamiboResult.Failure(i18n("請求參數無效"))
    return home.space.profile.get(userId).flatMapSuccess { profile ->
        if (userId != null) return@flatMapSuccess YamiboResult.Success(profile.toProfilePage())
        if (!profile.viewer.isLoggedIn) return@flatMapSuccess loginRequired()
        home.spacecp.appsession.get().flatMapSuccess { session ->
            val uid = session.user?.uid
            val hash = session.formHash
            when {
                uid == null -> loginRequired()
                uid != profile.user.uid || uid != profile.viewer.uid -> YamiboResult.Failure(i18n("登入帳號已變更"))
                hash == null || hash.value.isBlank() -> YamiboResult.Failure(i18n("登入狀態已失效，請重新登入"))
                else -> YamiboResult.Success(profile.toProfilePage(hash))
            }
        }
    }
}

internal fun ProfileResponse.toProfilePage(formHash: FormHash? = null): ProfilePage {
    val fields = profileFields.associate { it.id to it.valueText.trim() }
    fun field(id: String) = fields[id]?.takeUnless { it.isBlank() || it == "-" }
    fun credit(vararg titles: String) = user.extcredits.firstOrNull { it.title.trim() in titles }?.value ?: 0

    return ProfilePage(
        uid = user.uid,
        username = user.username,
        userGroup = user.group.title,
        adminGroup = user.group.adminGroup.ifBlank { null },
        points = credit("積分", "积分"),
        partner = credit("對象", "对象"),
        totalPoints = user.credits,
        avatarUrl = user.avatarUrl.ifBlank { null },
        avatarBackgroundUrl = null,
        signatureHtml = user.signatureHtml.ifBlank { null },
        gender = field("gender"),
        birthday = field("birthday"),
        qq = field("qq"),
        birthplace = field("birthplace") ?: listOfNotNull(
            field("birthprovince"), field("birthcity"), field("birthdist"), field("birthcommunity"),
        ).joinToString(" ").ifBlank { null },
        interests = field("interest"),
        education = field("education"),
        lastRecord = field("recentnote"),
        graduateSchool = field("graduateschool"),
        customTitle = user.customTitle.ifBlank { null },
        homepage = field("site")?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) },
        onlineHours = stats.onlineHours,
        registerTime = activity.registered.takeIf { it.timestamp > 0 || it.datetime.isNotBlank() }?.toTimeInfo(),
        lastVisit = activity.lastVisit.takeIf { it.timestamp > 0 || it.datetime.isNotBlank() }?.toTimeInfo(),
        formHash = formHash,
        canAddFriend = viewer.isLoggedIn && !permissions.isSelf && !permissions.isFriend,
        canSendPrivateMessage = viewer.isLoggedIn && !permissions.isSelf && permissions.canSendPrivateMessage,
    )
}

internal fun SpaceThreadResponse.toReplyPage() = UserSpaceThreadReplyPage(
    replies = replies.map { group ->
        ReplyItem(
            thread = group.thread.toThreadSummary(),
            posts = group.posts.map { ReplyPostItems(it.tid, it.pid, it.url, it.messagePreview) },
        )
    },
    pageNav = pagination.toPageNav(),
)

internal fun FriendPageType.toFriendView(): FriendView = when (this) {
    FriendPageType.MyFriend -> FriendView.Friends
    FriendPageType.OnlineMember -> FriendView.Online
    FriendPageType.MyVisitor -> FriendView.Visitors
    FriendPageType.MyTrace -> FriendView.Visited
}

internal fun FriendResponse.toFriendPage(type: FriendPageType) = UserSpaceFriendPage(
    type = type,
    users = users.map { friend ->
        UserSpaceFriendItem(
            user = friend.user.toUser(),
            profileUrl = friend.user.profileUrl,
            canMessage = friend.canMessage && friend.user.uid != viewer.uid,
            description = friend.description.ifBlank { null },
        )
    },
    pageNav = pagination.toPageNav(),
)

internal fun PrivateMessageResponse.toMessageList() = UserSpacePrivateMessagePage(
    messages = conversations.map { conversation ->
        PrivateMessageItem(
            user = conversation.target.toUser(),
            timeInfo = conversation.lastDateline.toTimeInfo(),
            title = conversation.target.username.ifBlank { conversation.subject },
            message = conversation.lastMessage,
            unreadCount = conversation.unreadCount.takeIf { it > 0 },
        )
    },
    unreadCount = unreadCount,
    pageNav = pagination.toPageNav(),
)

internal fun PrivateMessageResponse.toConversation(toUser: UserId) = PrivateMessagePage(
    toUser = toUser,
    title = target?.username?.takeIf { it.isNotBlank() } ?: i18n("聊天"),
    pmId = conversationId?.takeIf { it in 1L..Int.MAX_VALUE.toLong() }?.let { PrivateMessageId(it.toInt()) },
    messages = messages.map { message ->
        PrivateMessage(
            user = message.author.toUser(),
            messageType = if (message.isSelf) PrivateMessageType.Self else PrivateMessageType.Friend,
            contentHtml = message.contentHtml,
            timeInfo = message.dateline.toTimeInfo(),
        )
    },
    pageNav = pagination.toPageNav(),
)

internal fun NoticeResponse.toNoticePage() = UserSpaceNoticePage(
    notices = notices.map { notice ->
        NoticeItem(
            noticeId = notice.noticeId,
            type = when (notice.type.lowercase()) {
                "post" -> NoticeType.Post
                "postcomment" -> NoticeType.PostComment
                "rate" -> NoticeType.Rate
                "friend" -> NoticeType.Friend
                "system" -> NoticeType.System
                else -> NoticeType.Unknown
            },
            authorId = notice.author.uid.takeIf { it.value > 0 },
            avatarUrl = notice.author.avatarUrl.takeIf { it.isNotBlank() && notice.author.uid.value > 0 },
            timeInfo = notice.dateline.toTimeInfo(),
            contentHtml = notice.contentHtml,
        )
    },
    pageNav = pagination.toPageNav(),
)
