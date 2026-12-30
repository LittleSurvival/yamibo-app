package me.thenano.yamibo.yamibo_app.repository.userspace

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.page.BlogPage
import io.github.littlesurvival.dto.payload.BlogCommentPayload
import io.github.littlesurvival.dto.query.BlogCommentQuery
import io.github.littlesurvival.dto.query.BlogDetailQuery
import io.github.littlesurvival.dto.response.BlogCommentResponse
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.repository.BlogRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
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
            if (response.blog.blogId != blogId) return@flatMapSuccess invalidRequest()
            // Editors receive raw source too. The reader only needs rendered content.
            val readable = response.copy(blog = response.blog.copy(messageRaw = null))
            session.cache(response.viewer, blogPageCache, blogPageKey(blogId, userId, page), readable)
        }

    override suspend fun postBlogComment(
        blogId: BlogId,
        message: String,
        formHash: FormHash
    ): YamiboResult<BlogCommentResponse> = session.request {
        home.spacecp.comment.post(BlogCommentQuery(blogId), BlogCommentPayload(formHash, message))
    }

    override fun getCachedBlogPage(blogId: BlogId, userId: UserId?, page: Int): BlogPage? =
        blogPageCache.get(session.key(blogPageKey(blogId, userId, page)))

    override fun clearCachedBlog(blogId: BlogId) {
        blogPageCache.removeByPrefix(session.key(blogPagePrefix(blogId)))
    }

    private fun blogPagePrefix(blogId: BlogId): String = "${blogId.value}_"

    private fun blogPageKey(blogId: BlogId, userId: UserId?, page: Int): String =
        "${blogPagePrefix(blogId)}${userId?.value ?: "self"}_$page"
}
