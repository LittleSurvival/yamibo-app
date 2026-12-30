package me.thenano.yamibo.yamibo_app.model

import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId

private const val SITE = "https://bbs.yamibo.com/"

/** Public links for sharing and interactive WebViews. Data requests use YamiboClient. */
sealed class YamiboRoute(private val path: String) {
    fun build() = SITE + path

    data object Domain : YamiboRoute("") {
        fun toFullLink(path: String): String = when {
            path.startsWith("//") -> "https:$path"
            path.startsWith("https://", true) || path.startsWith("http://", true) -> path
            else -> SITE + path.removePrefix("/")
        }
    }

    data object Home : YamiboRoute("")
    data object Login : YamiboRoute("member.php?mod=logging&action=login&mobile=2")
    data object Sign : YamiboRoute("plugin.php?id=zqlj_sign")
    data object SendPrivateMessagePage : YamiboRoute("home.php?mod=spacecp&ac=pm&mobile=2")
    data object SendBlogPage : YamiboRoute("home.php?mod=spacecp&ac=blog&mobile=2")

    class Thread(tid: ThreadId) : YamiboRoute("forum.php?mod=viewthread&tid=${tid.value}&mobile=2")
    class TagPage(tagId: TagId) : YamiboRoute("misc.php?mod=tag&id=${tagId.value}&type=thread")
    class PostThread(forumId: ForumId) :
        YamiboRoute("forum.php?mod=post&action=newthread&fid=${forumId.value}&mobile=2")
    class PostReply(threadId: ThreadId, postId: PostId, page: Int = 1) :
        YamiboRoute("forum.php?mod=post&action=reply&tid=${threadId.value}&repquote=${postId.value}&page=$page&mobile=2")
    class ThreadReply(threadId: ThreadId, page: Int = 1) :
        YamiboRoute("forum.php?mod=post&action=reply&tid=${threadId.value}&reppost=0&page=$page&mobile=2")

    object UserSpace {
        object Blog {
            enum class ViewAllType { Latest, Hot }
        }
        enum class FriendPageType { MyFriend, OnlineMember, MyVisitor, MyTrace }
        enum class NotificationType(val target: String) { MyMessage("pm"), MyNotice("notice") }
        class Notification(type: NotificationType, page: Int) :
            YamiboRoute("home.php?mod=space&do=${type.target}&page=$page&mobile=2")
    }
}
