package me.thenano.yamibo.yamibo_app.repository.userspace

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.rest.home.space.blog.BlogDetailQuery
import io.github.littlesurvival.rest.home.spacecp.comment.BlogCommentRequest
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.model.page.BlogPage
import me.thenano.yamibo.yamibo_app.repository.BlogRepository
import me.thenano.yamibo.yamibo_app.repository.rest.toBlogPage
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import kotlin.time.Duration.Companion.hours

class BlogRepositoryImpl(
    cookieStore: CookieStore,
    yamiboClient: YamiboClient,
    diskCacheFactory: DiskCacheFactory,
    currentUid: () -> Int,
) : BlogRepository {
    private val session = UserSpaceSession(cookieStore, yamiboClient, currentUid)
    private val blogPageCache = diskCacheFactory.create<BlogPage>("blog_page", maxSize = 40, expiration = 12.hours)

    override suspend fun fetchBlogPage(blogId: BlogId, userId: UserId?, page: Int): YamiboResult<BlogPage> =
        session.request { home.space.blog.get(BlogDetailQuery(blogId, userId, page)) }.flatMapSuccess { response ->
            session.cache(response.viewer, blogPageCache, blogPageKey(blogId, userId, page), response.toBlogPage())
        }

    override suspend fun postBlogComment(
        blogId: BlogId,
        message: String,
        formHash: FormHash
    ): YamiboResult<String> = session.request {
        home.spacecp.comment.post(blogId, BlogCommentRequest(formHash, message))
    }.mapSuccess { it.message }

    override fun getCachedBlogPage(blogId: BlogId, userId: UserId?, page: Int): BlogPage? =
        blogPageCache.get(session.key(blogPageKey(blogId, userId, page)))

    override fun clearCachedBlog(blogId: BlogId) {
        blogPageCache.removeByPrefix(session.key(blogPagePrefix(blogId)))
    }

    private fun blogPagePrefix(blogId: BlogId): String = "${blogId.value}_"

    private fun blogPageKey(blogId: BlogId, userId: UserId?, page: Int): String =
        "${blogPagePrefix(blogId)}${userId?.value ?: "self"}_$page"
}
