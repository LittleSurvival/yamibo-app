package me.thenano.yamibo.yamibo_app.repository.userspace

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.PrivateMessageId
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.rest.home.space.blog.BlogListQuery
import io.github.littlesurvival.rest.home.space.blog.BlogOrder
import io.github.littlesurvival.rest.home.space.blog.BlogView
import io.github.littlesurvival.rest.home.space.thread.SpaceThreadType
import io.github.littlesurvival.rest.home.spacecp.friend.AddFriendRequest
import io.github.littlesurvival.rest.home.spacecp.pm.SendPrivateMessageQuery
import io.github.littlesurvival.rest.home.spacecp.pm.SendPrivateMessageRequest
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.model.YamiboRoute.UserSpace.Blog.ViewAllType
import me.thenano.yamibo.yamibo_app.model.YamiboRoute.UserSpace.FriendPageType
import me.thenano.yamibo.yamibo_app.model.page.*
import me.thenano.yamibo.yamibo_app.repository.UserSpaceRepository
import me.thenano.yamibo.yamibo_app.repository.forum.MessageTabUnread
import me.thenano.yamibo.yamibo_app.repository.rest.*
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
    private val replyCache = diskCacheFactory.create<UserSpaceThreadReplyPage>("userspace_replies", maxSize = 30, expiration = 12.hours)
    private val blogCache = diskCacheFactory.create<UserSpaceBlogPage>("userspace_blogs", maxSize = 30, expiration = 12.hours)
    private val friendCache = diskCacheFactory.create<UserSpaceFriendPage>("userspace_friends", maxSize = 20, expiration = 12.hours)
    private val messageCache = diskCacheFactory.create<UserSpacePrivateMessagePage>("userspace_messages", maxSize = 10, expiration = 2.hours)
    private val privateMessageCache = diskCacheFactory.create<PrivateMessagePage>("userspace_private_message", maxSize = 30, expiration = 2.hours)
    private val noticeCache = diskCacheFactory.create<UserSpaceNoticePage>("userspace_notices", maxSize = 10, expiration = 2.hours)

    override suspend fun fetchProfile(userId: UserId?): YamiboResult<ProfilePage> =
        session.request { home.space.profile.get(userId) }.flatMapSuccess { profile ->
            // Cached profiles contain no session form hash. AuthRepository owns the signed-in session.
            session.cache(profile.viewer, profileCache, profileKey(userId), profile.toProfilePage())
        }

    override suspend fun fetchThreads(userId: UserId?, page: Int): YamiboResult<UserSpaceThreadPage> =
        session.request { home.space.thread.get(userId, page = page) }.flatMapSuccess { response ->
            val threads = UserSpaceThreadPage(
                threads = response.threads.map { it.toThreadSummary() },
                pageNav = response.pagination.toPageNav(),
            )
            session.cache(response.viewer, threadCache, userPageKey(userId, page), threads)
        }

    override suspend fun fetchReplies(userId: UserId?, page: Int): YamiboResult<UserSpaceThreadReplyPage> =
        session.request { home.space.thread.get(userId, SpaceThreadType.Reply, page) }.flatMapSuccess { response ->
            session.cache(response.viewer, replyCache, userPageKey(userId, page), response.toReplyPage())
        }

    override suspend fun fetchMyBlogs(userId: UserId?, page: Int) =
        fetchBlogs("my", userId, page, BlogView.Mine)

    override suspend fun fetchFriendBlogs(page: Int) =
        fetchBlogs("friend", null, page, BlogView.Friends)

    override suspend fun fetchViewAllBlogs(type: ViewAllType, page: Int) =
        fetchBlogs("all_${type.name}", null, page, BlogView.All, when (type) {
            ViewAllType.Latest -> BlogOrder.Latest
            ViewAllType.Hot -> BlogOrder.Hot
        })

    private suspend fun fetchBlogs(
        type: String,
        userId: UserId?,
        page: Int,
        view: BlogView,
        order: BlogOrder = BlogOrder.Latest,
    ): YamiboResult<UserSpaceBlogPage> = session.request {
        home.space.blog.get(BlogListQuery(userId = userId, view = view, order = order, page = page))
    }.flatMapSuccess { response ->
        session.cache(response.viewer, blogCache, typedPageKey(type, userId, page), response.toBlogList())
    }

    override suspend fun fetchFriends(type: FriendPageType, page: Int): YamiboResult<UserSpaceFriendPage> =
        session.request { home.space.friend.get(type.toFriendView(), page) }.flatMapSuccess { response ->
            session.cache(response.viewer, friendCache, typedPageKey(type.name, null, page), response.toFriendPage(type))
        }

    override suspend fun fetchUnread(): YamiboResult<MessageTabUnread> =
        session.request { home.spacecp.appsession.get() }.flatMapSuccess { response ->
            when {
                response.user == null -> loginRequired()
                response.user?.uid?.value != session.currentUid() -> YamiboResult.Failure(i18n("登入帳號已變更"))
                else -> YamiboResult.Success(MessageTabUnread(response.unread.pm, response.unread.notice))
            }
        }

    override suspend fun fetchPrivateMessages(page: Int): YamiboResult<UserSpacePrivateMessagePage> =
        session.request { home.space.pm.get(page) }.flatMapSuccess { response ->
            session.cache(response.viewer, messageCache, page.toString(), response.toMessageList())
        }

    override suspend fun fetchAddFriendPopoutScreen(userId: UserId): YamiboResult<AddFriendPopoutScreen> =
        session.request { home.spacecp.friend.get(userId) }.flatMapSuccess { form ->
            when {
                form.viewer.uid.value != session.currentUid() -> YamiboResult.Failure(i18n("登入帳號已變更"))
                form.target.uid != userId -> YamiboResult.Failure(i18n("請求參數無效"))
                form.isFriend -> YamiboResult.Failure(i18n("你們已經是好友"))
                !form.canSubmit -> YamiboResult.Failure(i18n("已達好友人數上限"))
                else -> YamiboResult.Success(
                    AddFriendPopoutScreen(
                        user = form.target.toUser(),
                        availableOption = form.friendGroups.map { AddFriendOption(it.groupid, it.name) },
                    )
                )
            }
        }

    override suspend fun addFriend(
        userId: UserId,
        formHash: FormHash,
        note: String,
        groupId: Int,
    ): YamiboResult<String> = session.request {
        home.spacecp.friend.post(userId, AddFriendRequest(formHash, note, groupId))
    }.mapSuccess { it.message }

    override suspend fun fetchPrivateMessagePage(toUser: UserId, page: Int?): YamiboResult<PrivateMessagePage> =
        session.request { home.space.pm.get(toUser, page) }.flatMapSuccess { response ->
            if (response.view != "conversation" || response.target?.uid?.let { it != toUser } == true) {
                return@flatMapSuccess YamiboResult.Failure(i18n("請求參數無效"))
            }
            session.cache(
                response.viewer,
                privateMessageCache,
                privateMessageKey(toUser, page),
                response.toConversation(toUser),
                alias = privateMessageKey(toUser, response.pagination.page),
            )
        }

    override suspend fun sendPrivateMessage(
        privateMessageId: PrivateMessageId?,
        toUser: UserId,
        message: String,
        formHash: FormHash,
    ): YamiboResult<String> = session.request {
        home.spacecp.pm.post(
            SendPrivateMessageQuery(toUser, replyTo = privateMessageId?.takeIf { it.value > 0 }),
            SendPrivateMessageRequest(formHash, message),
        )
    }.mapSuccess { it.message }

    override suspend fun fetchNotices(page: Int): YamiboResult<UserSpaceNoticePage> =
        session.request { home.space.notice.get(page) }.flatMapSuccess { response ->
            session.cache(response.viewer, noticeCache, page.toString(), response.toNoticePage())
        }

    override fun getCachedProfile(userId: UserId?): ProfilePage? = profileCache.get(session.key(profileKey(userId)))
    override fun getCachedThreads(userId: UserId?, page: Int): UserSpaceThreadPage? =
        threadCache.get(session.key(userPageKey(userId, page)))
    override fun getCachedReplies(userId: UserId?, page: Int): UserSpaceThreadReplyPage? =
        replyCache.get(session.key(userPageKey(userId, page)))
    override fun getCachedMyBlogs(userId: UserId?, page: Int): UserSpaceBlogPage? =
        blogCache.get(session.key(typedPageKey("my", userId, page)))
    override fun getCachedFriendBlogs(page: Int): UserSpaceBlogPage? =
        blogCache.get(session.key(typedPageKey("friend", null, page)))
    override fun getCachedViewAllBlogs(type: ViewAllType, page: Int): UserSpaceBlogPage? =
        blogCache.get(session.key(typedPageKey("all_${type.name}", null, page)))
    override fun getCachedFriends(type: FriendPageType, page: Int): UserSpaceFriendPage? =
        friendCache.get(session.key(typedPageKey(type.name, null, page)))
    override fun getCachedPrivateMessages(page: Int): UserSpacePrivateMessagePage? = messageCache.get(session.key(page.toString()))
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

    override fun clearFriendPages(type: FriendPageType?) {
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
