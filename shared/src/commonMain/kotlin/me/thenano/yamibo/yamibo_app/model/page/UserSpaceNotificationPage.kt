package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.NoticeId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.User

@Serializable
data class UserSpacePrivateMessagePage(
    val messages: List<PrivateMessageItem>,
    val unreadCount: Int? = null,
    val pageNav: PageNav? = null
)

@Serializable
data class PrivateMessageItem(
    val user: User,
    val timeInfo: TimeInfo,
    val title: String,
    val message: String,
    val unreadCount: Int? = null
)

@Serializable
data class UserSpaceNoticePage(
    val notices: List<NoticeItem>,
    val pageNav: PageNav? = null
)

@Serializable
data class NoticeItem(
    val noticeId: NoticeId,
    val type: NoticeType,
    val avatarUrl: String?,
    val timeInfo: TimeInfo,
    val contentHtml: String,
    val authorId: UserId? = null,
)

@Serializable
enum class NoticeType {
    Post,
    PostComment,
    Rate,
    Friend,
    System,
    Unknown
}
