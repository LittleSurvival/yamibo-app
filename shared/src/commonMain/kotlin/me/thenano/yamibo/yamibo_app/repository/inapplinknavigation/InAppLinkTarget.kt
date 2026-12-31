package me.thenano.yamibo.yamibo_app.repository.inapplinknavigation

import io.github.littlesurvival.dto.model.FavoriteType
import io.github.littlesurvival.dto.model.ProfileSection
import io.github.littlesurvival.dto.model.SpaceCommentTarget
import io.github.littlesurvival.dto.page.ThreadInfo
import io.github.littlesurvival.dto.query.BlogOrder
import io.github.littlesurvival.dto.query.TagContentType
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.value.AlbumId
import io.github.littlesurvival.dto.value.AlbumPictureId
import io.github.littlesurvival.dto.value.AnnouncementId
import io.github.littlesurvival.dto.value.BlogCommentId
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.ConversationId
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository

enum class SpaceTab {
    Profile, Threads, Replies, MyBlogs, FriendBlogs, ViewAllBlogs,
    Friends, FriendRequests, Blacklist, Online, Visitors, Traces,
}

sealed interface InAppLinkTarget {
    data class ForumTarget(val fid: ForumId, val title: String? = null, val page: Int? = null) : InAppLinkTarget
    data class ForumThreadTarget(
        val tid: ThreadId, val title: String, val fid: ForumId?, val authorId: UserId? = null,
        val page: Int = 1, val pid: PostId? = null,
    ) : InAppLinkTarget
    data class SmartComicPostTarget(val thread: ThreadInfo, val page: Int, val pid: PostId) : InAppLinkTarget
    data class ThreadReaderTarget(
        val tid: ThreadId,
        val title: String,
        val threadType: ReadHistoryRepository.ThreadEntryType,
        val authorId: UserId? = null,
        val initialPage: Int = 1,
        val targetPid: PostId? = null,
        val query: ThreadQuery? = null,
    ) : InAppLinkTarget

    data class NovelDetailTarget(
        val tid: ThreadId,
        val title: String,
        val authorId: UserId? = null,
        val notice: String? = null,
    ) : InAppLinkTarget

    data class CommentReaderTarget(
        val tid: ThreadId,
        val postTitle: String,
        val oPostId: PostId,
        val authorId: UserId,
        val targetCommentPid: PostId? = null,
    ) : InAppLinkTarget

    data class UserSpaceTarget(val userId: UserId, val titleHint: String? = null) : InAppLinkTarget
    data class SpaceList(
        val tab: SpaceTab,
        val userId: UserId? = null,
        val page: Int = 1,
        val order: BlogOrder = BlogOrder.Latest,
    ) : InAppLinkTarget

    sealed interface SpaceDialog : InAppLinkTarget
    data class ProfileEditor(val section: ProfileSection?) : SpaceDialog
    data object AvatarEditor : SpaceDialog
    data class AddFriend(val userId: UserId) : SpaceDialog
    data class ManageFriend(val userId: UserId, val page: Int, val editNote: Boolean) : SpaceDialog
    data class BlogReaderTarget(val blogId: BlogId, val userId: UserId? = null, val titleHint: String? = null) : InAppLinkTarget
    data class TagDetailTarget(val tagId: TagId, val title: String, val page: Int? = null) : InAppLinkTarget
    data class ForumEditor(
        val forum: ForumId?, val thread: ThreadId? = null, val quote: PostId? = null,
        val edit: PostId? = null, val poll: Boolean = false,
    ) : InAppLinkTarget
    data class Tags(val id: TagId?, val name: String?, val type: TagContentType?, val page: Int) : InAppLinkTarget
    data class WebsiteFavorites(val type: FavoriteType) : InAppLinkTarget
    data class PrivateMessage(val uid: UserId?, val page: Int? = null) : InAppLinkTarget
    data object ComposeMessage : InAppLinkTarget
    data class GroupMessage(val plid: ConversationId, val page: Int?) : InAppLinkTarget
    data class Announcements(val id: AnnouncementId? = null, val page: Int = 1) : InAppLinkTarget
    data object Notices : InAppLinkTarget
    data class BlogEditor(val id: BlogId?) : InAppLinkTarget
    data object BlogManager : InAppLinkTarget
    data class Albums(val album: AlbumId?, val picture: AlbumPictureId?) : InAppLinkTarget
    data class SpaceComment(val target: SpaceCommentTarget, val replyTo: BlogCommentId?) : InAppLinkTarget
    data class WebOnlyTarget(val url: String) : InAppLinkTarget
    data class UnsupportedTarget(val url: String) : InAppLinkTarget
}
