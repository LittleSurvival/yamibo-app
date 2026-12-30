package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.FriendSubmitField
import io.github.littlesurvival.dto.page.GroupMessagePage
import io.github.littlesurvival.dto.page.PrivateMessageListPage
import io.github.littlesurvival.dto.page.PrivateMessagePage
import io.github.littlesurvival.dto.page.ProfilePage
import io.github.littlesurvival.dto.page.UserSpaceBlogPage
import io.github.littlesurvival.dto.page.UserSpaceFriendPage
import io.github.littlesurvival.dto.page.UserSpaceNoticePage
import io.github.littlesurvival.dto.page.UserSpaceThreadPage
import io.github.littlesurvival.dto.query.BlogOrder
import io.github.littlesurvival.dto.query.FriendView
import io.github.littlesurvival.dto.response.AddFriendResponse
import io.github.littlesurvival.dto.response.FriendResponse
import io.github.littlesurvival.dto.response.SendPrivateMessageResponse
import io.github.littlesurvival.dto.response.UnreadFlags
import io.github.littlesurvival.dto.value.ConversationId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.PrivateMessageId
import io.github.littlesurvival.dto.value.UserId

/** A legacy form with no direction can only start a request, never accept one. */
val AddFriendResponse.friendAction: FriendSubmitField?
    get() = when {
        isFriend || hasOutgoingRequest == true || !canSubmit -> null
        hasIncomingRequest == true -> submitField?.takeIf { it == FriendSubmitField.Accept }
        submitField == FriendSubmitField.Accept -> null
        else -> FriendSubmitField.Request
    }

interface UserSpaceRepository {
    suspend fun fetchProfile(userId: UserId? = null): YamiboResult<ProfilePage>
    suspend fun fetchThreads(userId: UserId? = null, page: Int = 1): YamiboResult<UserSpaceThreadPage>
    suspend fun fetchReplies(userId: UserId? = null, page: Int = 1): YamiboResult<UserSpaceThreadPage>
    suspend fun fetchMyBlogs(userId: UserId? = null, page: Int = 1): YamiboResult<UserSpaceBlogPage>
    suspend fun fetchFriendBlogs(page: Int = 1): YamiboResult<UserSpaceBlogPage>
    suspend fun fetchViewAllBlogs(
        type: BlogOrder = BlogOrder.Latest,
        page: Int = 1
    ): YamiboResult<UserSpaceBlogPage>
    suspend fun fetchFriends(
        type: FriendView,
        page: Int = 1
    ): YamiboResult<UserSpaceFriendPage>
    suspend fun fetchUnread(): YamiboResult<UnreadFlags>
    suspend fun fetchPrivateMessages(page: Int = 1): YamiboResult<PrivateMessageListPage>
    suspend fun fetchAddFriendForm(userId: UserId): YamiboResult<AddFriendResponse>
    suspend fun addFriend(
        form: AddFriendResponse,
        formHash: FormHash,
        note: String = "",
        groupId: Int = 0,
    ): YamiboResult<FriendResponse>
    suspend fun fetchPrivateMessagePage(toUser: UserId, page: Int? = null): YamiboResult<PrivateMessagePage>
    suspend fun fetchGroupMessagePage(plid: ConversationId, page: Int? = null): YamiboResult<GroupMessagePage>
    suspend fun sendPrivateMessage(
        replyTo: PrivateMessageId?,
        toUser: UserId,
        message: String,
        formHash: FormHash,
    ): YamiboResult<SendPrivateMessageResponse>
    suspend fun fetchNotices(page: Int = 1): YamiboResult<UserSpaceNoticePage>

    fun getCachedProfile(userId: UserId? = null): ProfilePage?
    fun getCachedThreads(userId: UserId? = null, page: Int = 1): UserSpaceThreadPage?
    fun getCachedReplies(userId: UserId? = null, page: Int = 1): UserSpaceThreadPage?
    fun getCachedMyBlogs(userId: UserId? = null, page: Int = 1): UserSpaceBlogPage?
    fun getCachedFriendBlogs(page: Int = 1): UserSpaceBlogPage?
    fun getCachedViewAllBlogs(type: BlogOrder, page: Int = 1): UserSpaceBlogPage?
    fun getCachedFriends(type: FriendView, page: Int = 1): UserSpaceFriendPage?
    fun getCachedPrivateMessages(page: Int = 1): PrivateMessageListPage?
    fun getCachedPrivateMessagePage(toUser: UserId, page: Int? = null): PrivateMessagePage?
    fun getCachedNotices(page: Int = 1): UserSpaceNoticePage?

    fun clearUserPages(userId: UserId?)
    fun clearFriendPages(type: FriendView? = null)
    fun clearMessagePages()
    fun clearPrivateMessagePages(toUser: UserId)
    fun clearNoticePages()
}
