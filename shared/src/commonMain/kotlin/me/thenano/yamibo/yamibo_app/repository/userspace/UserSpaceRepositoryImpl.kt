package me.thenano.yamibo.yamibo_app.repository.userspace

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.model.FriendSubmitField
import io.github.littlesurvival.dto.page.GroupMessagePage
import io.github.littlesurvival.dto.page.PrivateMessageListPage
import io.github.littlesurvival.dto.page.PrivateMessagePage
import io.github.littlesurvival.dto.page.ProfilePage
import io.github.littlesurvival.dto.page.UserSpaceBlogPage
import io.github.littlesurvival.dto.page.UserSpaceFriendPage
import io.github.littlesurvival.dto.page.UserSpaceNoticePage
import io.github.littlesurvival.dto.page.UserSpaceThreadPage
import io.github.littlesurvival.dto.payload.AddFriendPayload
import io.github.littlesurvival.dto.payload.SendPrivateMessagePayload
import io.github.littlesurvival.dto.query.AddFriendQuery
import io.github.littlesurvival.dto.query.BlogListQuery
import io.github.littlesurvival.dto.query.BlogOrder
import io.github.littlesurvival.dto.query.BlogView
import io.github.littlesurvival.dto.query.FriendQuery
import io.github.littlesurvival.dto.query.FriendView
import io.github.littlesurvival.dto.query.GroupMessageQuery
import io.github.littlesurvival.dto.query.PageQuery
import io.github.littlesurvival.dto.query.PrivateMessageQuery
import io.github.littlesurvival.dto.query.ProfileQuery
import io.github.littlesurvival.dto.query.SendPrivateMessageQuery
import io.github.littlesurvival.dto.query.SpaceThreadQuery
import io.github.littlesurvival.dto.query.SpaceThreadType
import io.github.littlesurvival.dto.response.AddFriendResponse
import io.github.littlesurvival.dto.response.FriendResponse
import io.github.littlesurvival.dto.response.SendPrivateMessageResponse
import io.github.littlesurvival.dto.response.UnreadFlags
import io.github.littlesurvival.dto.value.ConversationId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.PrivateMessageId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.UserSpaceRepository
import me.thenano.yamibo.yamibo_app.repository.friendAction
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import kotlin.time.Duration.Companion.hours

class UserSpaceRepositoryImpl(
    cookieStore: CookieStore,
    yamiboClient: YamiboClient,
    diskCacheFactory: DiskCacheFactory,
    currentUid: () -> Int,
) : UserSpaceRepository {
    private val session = UserSpaceSession(cookieStore, yamiboClient, currentUid)
    private val profileCache = diskCacheFactory.create<ProfilePage>("userspace_profile", maxSize = 20, expiration = 12.hours)
    private val threadCache = diskCacheFactory.create<UserSpaceThreadPage>("userspace_threads", maxSize = 30, expiration = 12.hours)
    private val replyCache = diskCacheFactory.create<UserSpaceThreadPage>("userspace_replies", maxSize = 30, expiration = 12.hours)
    private val blogCache = diskCacheFactory.create<UserSpaceBlogPage>("userspace_blogs", maxSize = 30, expiration = 12.hours)
    private val friendCache = diskCacheFactory.create<UserSpaceFriendPage>("userspace_friends", maxSize = 20, expiration = 12.hours)
    private val messageCache = diskCacheFactory.create<PrivateMessageListPage>("userspace_messages", maxSize = 10, expiration = 2.hours)
    private val privateMessageCache = diskCacheFactory.create<PrivateMessagePage>("userspace_private_message", maxSize = 30, expiration = 2.hours)
    private val noticeCache = diskCacheFactory.create<UserSpaceNoticePage>("userspace_notices", maxSize = 10, expiration = 2.hours)

    override suspend fun fetchProfile(userId: UserId?): YamiboResult<ProfilePage> =
        session.request { home.space.profile.get(ProfileQuery(userId)) }.flatMapSuccess { profile ->
            if (profile.user.uid != (userId ?: profile.viewer.uid)) return@flatMapSuccess invalidRequest()
            session.cache(profile.viewer, profileCache, profileKey(userId), profile)
        }

    override suspend fun fetchThreads(userId: UserId?, page: Int): YamiboResult<UserSpaceThreadPage> =
        session.request { home.space.thread.get(SpaceThreadQuery(userId, page = page)) }.flatMapSuccess { response ->
            if (response.user.uid != (userId ?: response.viewer.uid)) return@flatMapSuccess invalidRequest()
            session.cache(response.viewer, threadCache, userPageKey(userId, page), response)
        }

    override suspend fun fetchReplies(userId: UserId?, page: Int): YamiboResult<UserSpaceThreadPage> =
        session.request { home.space.thread.get(SpaceThreadQuery(userId, SpaceThreadType.Reply, page)) }.flatMapSuccess { response ->
            if (response.user.uid != (userId ?: response.viewer.uid)) return@flatMapSuccess invalidRequest()
            session.cache(response.viewer, replyCache, userPageKey(userId, page), response)
        }

    override suspend fun fetchMyBlogs(userId: UserId?, page: Int) =
        fetchBlogs("my", userId, page, BlogView.Mine)

    override suspend fun fetchFriendBlogs(page: Int) =
        fetchBlogs("friend", null, page, BlogView.Friends)

    override suspend fun fetchViewAllBlogs(type: BlogOrder, page: Int) =
        fetchBlogs("all_${type.name}", null, page, BlogView.All, type)

    private suspend fun fetchBlogs(
        type: String,
        userId: UserId?,
        page: Int,
        view: BlogView,
        order: BlogOrder = BlogOrder.Latest,
    ): YamiboResult<UserSpaceBlogPage> = session.request {
        home.space.blog.get(BlogListQuery(userId = userId, view = view, order = order, page = page))
    }.flatMapSuccess { response ->
        session.cache(response.viewer, blogCache, typedPageKey(type, userId, page), response)
    }

    override suspend fun fetchFriends(type: FriendView, page: Int): YamiboResult<UserSpaceFriendPage> =
        session.request { home.space.friend.get(FriendQuery(type, page)) }.flatMapSuccess { response ->
            session.cache(response.viewer, friendCache, typedPageKey(type.name, null, page), response)
        }

    override suspend fun fetchUnread(): YamiboResult<UnreadFlags> =
        session.request { home.spacecp.appsession.get() }.flatMapSuccess { response ->
            val uid = response.user?.uid?.value ?: return@flatMapSuccess loginRequired()
            if (uid != session.currentUid()) return@flatMapSuccess YamiboResult.Failure(i18n("登入帳號已變更"))
            YamiboResult.Success(response.unread)
        }

    override suspend fun fetchPrivateMessages(page: Int): YamiboResult<PrivateMessageListPage> =
        session.request { home.space.pm.get(PageQuery(page)) }.flatMapSuccess { response ->
            if (!response.viewer.isLoggedIn) return@flatMapSuccess loginRequired()
            session.cache(response.viewer, messageCache, page.toString(), response)
        }

    override suspend fun fetchAddFriendForm(userId: UserId): YamiboResult<AddFriendResponse> =
        session.request { home.spacecp.friend.get(AddFriendQuery(userId)) }.flatMapSuccess { form ->
            when {
                !form.viewer.isLoggedIn -> loginRequired()
                form.viewer.uid.value != session.currentUid() -> YamiboResult.Failure(i18n("登入帳號已變更"))
                form.target.uid != userId -> invalidRequest()
                else -> YamiboResult.Success(form)
            }
        }

    override suspend fun addFriend(
        form: AddFriendResponse,
        formHash: FormHash,
        note: String,
        groupId: Int,
    ): YamiboResult<FriendResponse> = session.request {
        if (!form.viewer.isLoggedIn || form.viewer.uid.value != session.currentUid()) return@request loginRequired()
        val action = form.friendAction ?: return@request invalidRequest()
        val payload = AddFriendPayload(
            formHash = formHash,
            note = if (action == FriendSubmitField.Request) note else "",
            groupId = groupId,
            submitField = action,
        )
        home.spacecp.friend.post(AddFriendQuery(form.target.uid), payload)
    }

    override suspend fun fetchPrivateMessagePage(toUser: UserId, page: Int?): YamiboResult<PrivateMessagePage> =
        session.request { home.space.pm.get(PrivateMessageQuery(toUser, page)) }.flatMapSuccess { response ->
            if (!response.viewer.isLoggedIn) return@flatMapSuccess loginRequired()
            if (response.target.uid != toUser) return@flatMapSuccess invalidRequest()
            session.cache(
                response.viewer,
                privateMessageCache,
                privateMessageKey(toUser, page),
                response,
                alias = privateMessageKey(toUser, response.pagination.page),
            )
        }

    override suspend fun fetchGroupMessagePage(plid: ConversationId, page: Int?): YamiboResult<GroupMessagePage> =
        session.request { home.space.pm.get(GroupMessageQuery(plid, page)) }.flatMapSuccess { response ->
            if (!response.viewer.isLoggedIn || response.viewer.uid.value != session.currentUid()) {
                return@flatMapSuccess loginRequired()
            }
            // Opening the latest nonempty group page marks it read.
            if (response.messages.isNotEmpty() && (page == null || response.pagination.hasMore == false)) {
                clearMessagePages()
            }
            YamiboResult.Success(response)
        }

    override suspend fun sendPrivateMessage(
        replyTo: PrivateMessageId?,
        toUser: UserId,
        message: String,
        formHash: FormHash,
    ): YamiboResult<SendPrivateMessageResponse> = session.request {
        home.spacecp.pm.post(
            SendPrivateMessageQuery(toUser, replyTo = replyTo?.takeIf { it.value > 0 }),
            SendPrivateMessagePayload(formHash, message),
        )
    }

    override suspend fun fetchNotices(page: Int): YamiboResult<UserSpaceNoticePage> =
        session.request { home.space.notice.get(PageQuery(page)) }.flatMapSuccess { response ->
            if (!response.viewer.isLoggedIn) return@flatMapSuccess loginRequired()
            session.cache(response.viewer, noticeCache, page.toString(), response)
        }

    override fun getCachedProfile(userId: UserId?): ProfilePage? = profileCache.get(session.key(profileKey(userId)))
    override fun getCachedThreads(userId: UserId?, page: Int): UserSpaceThreadPage? =
        threadCache.get(session.key(userPageKey(userId, page)))
    override fun getCachedReplies(userId: UserId?, page: Int): UserSpaceThreadPage? =
        replyCache.get(session.key(userPageKey(userId, page)))
    override fun getCachedMyBlogs(userId: UserId?, page: Int): UserSpaceBlogPage? =
        blogCache.get(session.key(typedPageKey("my", userId, page)))
    override fun getCachedFriendBlogs(page: Int): UserSpaceBlogPage? =
        blogCache.get(session.key(typedPageKey("friend", null, page)))
    override fun getCachedViewAllBlogs(type: BlogOrder, page: Int): UserSpaceBlogPage? =
        blogCache.get(session.key(typedPageKey("all_${type.name}", null, page)))
    override fun getCachedFriends(type: FriendView, page: Int): UserSpaceFriendPage? =
        friendCache.get(session.key(typedPageKey(type.name, null, page)))
    override fun getCachedPrivateMessages(page: Int): PrivateMessageListPage? = messageCache.get(session.key(page.toString()))
    override fun getCachedPrivateMessagePage(toUser: UserId, page: Int?): PrivateMessagePage? =
        privateMessageCache.get(session.key(privateMessageKey(toUser, page)))
    override fun getCachedNotices(page: Int): UserSpaceNoticePage? = noticeCache.get(session.key(page.toString()))

    override fun clearUserPages(userId: UserId?) {
        val prefix = session.key(userPagePrefix(userId))
        threadCache.removeByPrefix(prefix)
        replyCache.removeByPrefix(prefix)
        blogCache.removeByPrefix(session.key(typedPagePrefix("my", userId)))
        profileCache.remove(session.key(profileKey(userId)))
    }

    override fun clearFriendPages(type: FriendView?) {
        friendCache.removeByPrefix(session.key(type?.let { "${it.name}_" }.orEmpty()))
    }

    override fun clearMessagePages() = messageCache.removeByPrefix(session.key())

    override fun clearPrivateMessagePages(toUser: UserId) =
        privateMessageCache.removeByPrefix(session.key("${toUser.value}_"))

    override fun clearNoticePages() = noticeCache.removeByPrefix(session.key())

    private fun profileKey(userId: UserId?): String = userId?.value?.toString() ?: "self"

    private fun userPagePrefix(userId: UserId?): String = "${profileKey(userId)}_"

    private fun userPageKey(userId: UserId?, page: Int): String = "${userPagePrefix(userId)}$page"

    private fun typedPagePrefix(type: String, userId: UserId?): String = "${type}_${userPagePrefix(userId)}"

    private fun typedPageKey(type: String, userId: UserId?, page: Int): String = "${typedPagePrefix(type, userId)}$page"

    private fun privateMessageKey(toUser: UserId, page: Int?): String = "${toUser.value}_${page ?: "latest"}"
}
