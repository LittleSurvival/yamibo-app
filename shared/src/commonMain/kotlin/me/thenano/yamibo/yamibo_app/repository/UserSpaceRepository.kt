package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.PrivateMessageId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.model.YamiboRoute
import me.thenano.yamibo.yamibo_app.model.page.AddFriendPopoutScreen
import me.thenano.yamibo.yamibo_app.model.page.PrivateMessagePage
import me.thenano.yamibo.yamibo_app.model.page.ProfilePage
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceBlogPage
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceFriendPage
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceNoticePage
import me.thenano.yamibo.yamibo_app.model.page.UserSpacePrivateMessagePage
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceThreadPage
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceThreadReplyPage
import me.thenano.yamibo.yamibo_app.repository.forum.MessageTabUnread

interface UserSpaceRepository {
    suspend fun fetchProfile(userId: UserId? = null): YamiboResult<ProfilePage>
    suspend fun fetchThreads(userId: UserId? = null, page: Int = 1): YamiboResult<UserSpaceThreadPage>
    suspend fun fetchReplies(userId: UserId? = null, page: Int = 1): YamiboResult<UserSpaceThreadReplyPage>
    suspend fun fetchMyBlogs(userId: UserId? = null, page: Int = 1): YamiboResult<UserSpaceBlogPage>
    suspend fun fetchFriendBlogs(page: Int = 1): YamiboResult<UserSpaceBlogPage>
    suspend fun fetchViewAllBlogs(
        type: YamiboRoute.UserSpace.Blog.ViewAllType = YamiboRoute.UserSpace.Blog.ViewAllType.Latest,
        page: Int = 1
    ): YamiboResult<UserSpaceBlogPage>
    suspend fun fetchFriends(
        type: YamiboRoute.UserSpace.FriendPageType,
        page: Int = 1
    ): YamiboResult<UserSpaceFriendPage>
    suspend fun fetchUnread(): YamiboResult<MessageTabUnread>
    suspend fun fetchPrivateMessages(page: Int = 1): YamiboResult<UserSpacePrivateMessagePage>
    suspend fun fetchAddFriendPopoutScreen(userId: UserId): YamiboResult<AddFriendPopoutScreen>
    suspend fun addFriend(
        userId: UserId,
        formHash: FormHash,
        note: String = "",
        groupId: Int = 1,
    ): YamiboResult<String>
    suspend fun fetchPrivateMessagePage(toUser: UserId, page: Int? = null): YamiboResult<PrivateMessagePage>
    suspend fun sendPrivateMessage(
        privateMessageId: PrivateMessageId?,
        toUser: UserId,
        message: String,
        formHash: FormHash,
    ): YamiboResult<String>
    suspend fun fetchNotices(page: Int = 1): YamiboResult<UserSpaceNoticePage>

    fun getCachedProfile(userId: UserId? = null): ProfilePage?
    fun getCachedThreads(userId: UserId? = null, page: Int = 1): UserSpaceThreadPage?
    fun getCachedReplies(userId: UserId? = null, page: Int = 1): UserSpaceThreadReplyPage?
    fun getCachedMyBlogs(userId: UserId? = null, page: Int = 1): UserSpaceBlogPage?
    fun getCachedFriendBlogs(page: Int = 1): UserSpaceBlogPage?
    fun getCachedViewAllBlogs(type: YamiboRoute.UserSpace.Blog.ViewAllType, page: Int = 1): UserSpaceBlogPage?
    fun getCachedFriends(type: YamiboRoute.UserSpace.FriendPageType, page: Int = 1): UserSpaceFriendPage?
    fun getCachedPrivateMessages(page: Int = 1): UserSpacePrivateMessagePage?
    fun getCachedPrivateMessagePage(toUser: UserId, page: Int? = null): PrivateMessagePage?
    fun getCachedNotices(page: Int = 1): UserSpaceNoticePage?

    fun clearUserPages(userId: UserId?)
    fun clearFriendPages(type: YamiboRoute.UserSpace.FriendPageType? = null)
    fun clearMessagePages()
    fun clearPrivateMessagePages(toUser: UserId)
    fun clearNoticePages()
}
