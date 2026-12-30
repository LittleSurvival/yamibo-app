package me.thenano.yamibo.yamibo_app.repository.userspace

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.SpaceCommentTarget
import io.github.littlesurvival.dto.page.BlogPage
import io.github.littlesurvival.dto.payload.BlogClassPayload
import io.github.littlesurvival.dto.payload.BlogCommentPayload
import io.github.littlesurvival.dto.payload.BlogPasswordPayload
import io.github.littlesurvival.dto.payload.CreateBlogPayload
import io.github.littlesurvival.dto.payload.DeleteBlogClassPayload
import io.github.littlesurvival.dto.payload.DeleteBlogCommentPayload
import io.github.littlesurvival.dto.payload.DeleteBlogPayload
import io.github.littlesurvival.dto.payload.EditBlogCommentPayload
import io.github.littlesurvival.dto.payload.UpdateBlogPayload
import io.github.littlesurvival.dto.query.BlogClassQuery
import io.github.littlesurvival.dto.query.BlogCommentQuery
import io.github.littlesurvival.dto.query.BlogDetailQuery
import io.github.littlesurvival.dto.query.BlogListQuery
import io.github.littlesurvival.dto.query.DeleteBlogQuery
import io.github.littlesurvival.dto.query.EditBlogCommentQuery
import io.github.littlesurvival.dto.query.EditBlogQuery
import io.github.littlesurvival.dto.query.SpaceCommentQuery
import io.github.littlesurvival.dto.response.BlogCommentFormResponse
import io.github.littlesurvival.dto.value.BlogClassId
import io.github.littlesurvival.dto.value.BlogCommentId
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.repository.BlogRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import kotlin.time.Duration.Companion.hours

class BlogRepositoryImpl(
    cookieStore: CookieStore,
    yamiboClient: YamiboClient,
    diskCacheFactory: DiskCacheFactory,
    currentUid: () -> Int,
) : BlogRepository {
    private val session = UserSpaceSession(cookieStore, yamiboClient, currentUid)
    override val albums = AlbumRepository(session)
    private val blogPageCache = diskCacheFactory.create<BlogPage>("blog_page", maxSize = 40, expiration = 12.hours)

    override suspend fun fetchBlogPage(blogId: BlogId, userId: UserId?, page: Int): YamiboResult<BlogPage> {
        val result = session.request { home.space.blog.get(BlogDetailQuery(blogId, userId, page)) }
        if (result is YamiboResult.ApiFailure && result.statusCode in setOf(403, 404)) clearCachedBlog(blogId)
        return result.flatMapSuccess { response ->
            if (response.blog.blogId != blogId) return@flatMapSuccess invalidRequest()
            if (response.viewer.uid.value != session.currentUid() || !response.viewer.isLoggedIn && session.currentUid() > 0) {
                return@flatMapSuccess loginRequired()
            }
            // An unlock belongs to one login. Keep private content and raw editor source off disk.
            val readable = response.copy(blog = response.blog.copy(messageRaw = null))
            if (readable.blog.privacy != 0) {
                clearCachedBlog(blogId)
                YamiboResult.Success(readable)
            } else {
                session.cache(response.viewer, blogPageCache, blogPageKey(blogId, userId, page), readable)
            }
        }
    }

    override suspend fun unlockBlog(blogId: BlogId, password: String, hash: FormHash) = session.request {
        home.misc.inputpwd.post(BlogPasswordPayload(hash, blogId, password))
    }

    override fun getCachedBlogPage(blogId: BlogId, userId: UserId?, page: Int) =
        blogPageCache.get(session.key(blogPageKey(blogId, userId, page)))?.takeIf { it.blog.privacy == 0 }

    override fun clearCachedBlog(blogId: BlogId) {
        blogPageCache.removeByPrefix(session.key(blogPagePrefix(blogId)))
    }

    private fun blogPagePrefix(blogId: BlogId) = "${blogId.value}_"

    private fun blogPageKey(blogId: BlogId, userId: UserId?, page: Int) =
        "${blogPagePrefix(blogId)}${userId?.value ?: "self"}_$page"

    override suspend fun fetchMyBlogs(classId: BlogClassId?, page: Int) = session.request {
        home.space.blog.get(BlogListQuery(classId = classId, page = page))
    }.flatMapSuccess { result ->
        if (result.viewer.isLoggedIn && result.viewer.uid.value == session.currentUid()) YamiboResult.Success(result)
        else loginRequired()
    }

    override suspend fun fetchBlogForm(blogId: BlogId?) = session.request {
        if (blogId == null) home.spacecp.blog.get() else home.spacecp.blog.get(EditBlogQuery(blogId))
    }.flatMapSuccess { form ->
        if (form.viewer.uid.value == session.currentUid()) YamiboResult.Success(form) else loginRequired()
    }

    override suspend fun createBlog(payload: CreateBlogPayload) = session.request { home.spacecp.blog.post(payload) }

    override suspend fun updateBlog(blogId: BlogId, payload: UpdateBlogPayload) = session.request {
        home.spacecp.blog.post(EditBlogQuery(blogId), payload)
    }.invalidate(blogId)

    override suspend fun deleteBlog(blogId: BlogId, hash: FormHash) = session.request {
        home.spacecp.blog.post(DeleteBlogQuery(blogId), DeleteBlogPayload(hash))
    }.invalidate(blogId)

    override suspend fun fetchClasses() = session.request { home.spacecp.blogClass.get() }.flatMapSuccess { result ->
        if (result.viewer.isLoggedIn && result.viewer.uid.value == session.currentUid()) YamiboResult.Success(result)
        else loginRequired()
    }

    override suspend fun saveClass(classId: BlogClassId?, name: String, hash: FormHash) = session.request {
        val payload = BlogClassPayload(hash, name)
        if (classId == null) home.spacecp.blogClass.add(payload)
        else home.spacecp.blogClass.edit(BlogClassQuery(classId), payload)
    }

    override suspend fun deleteClass(classId: BlogClassId, hash: FormHash) = session.request {
        home.spacecp.blogClass.delete(BlogClassQuery(classId), DeleteBlogClassPayload(hash))
    }

    override suspend fun postBlogComment(
        blogId: BlogId,
        message: String,
        formHash: FormHash,
        replyTo: BlogCommentId?,
    ) = session.request {
        home.spacecp.comment.post(BlogCommentQuery(blogId, replyTo), BlogCommentPayload(formHash, message))
    }.invalidate(blogId)

    override suspend fun fetchCommentForm(blogId: BlogId, commentId: BlogCommentId) = session.request {
        home.spacecp.comment.get(EditBlogCommentQuery(blogId, commentId))
    }

    override suspend fun editComment(form: BlogCommentFormResponse, message: String) = session.request {
        home.spacecp.comment.post(
            EditBlogCommentQuery(form.comment.blogId, form.comment.commentId),
            EditBlogCommentPayload(form.formHash, message),
        )
    }.invalidate(form.comment.blogId)

    override suspend fun deleteComment(blogId: BlogId, commentId: BlogCommentId, hash: FormHash) = session.request {
        home.spacecp.comment.delete(EditBlogCommentQuery(blogId, commentId), DeleteBlogCommentPayload(hash))
    }.invalidate(blogId)

    override suspend fun postSpaceComment(
        target: SpaceCommentTarget,
        message: String,
        hash: FormHash,
        replyTo: BlogCommentId?,
    ) = session.request {
        home.spacecp.comment.post(SpaceCommentQuery(target, replyTo), BlogCommentPayload(hash, message))
    }.mapSuccess { result ->
        if (target is SpaceCommentTarget.Blog) clearCachedBlog(target.id)
        result
    }

    private fun <T> YamiboResult<T>.invalidate(blogId: BlogId) = mapSuccess {
        clearCachedBlog(blogId)
        it
    }
}
