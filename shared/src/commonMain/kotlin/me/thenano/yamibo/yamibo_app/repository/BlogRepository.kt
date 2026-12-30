package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.SpaceCommentTarget
import io.github.littlesurvival.dto.page.BlogPage
import io.github.littlesurvival.dto.page.UserSpaceBlogPage
import io.github.littlesurvival.dto.payload.CreateBlogPayload
import io.github.littlesurvival.dto.payload.UpdateBlogPayload
import io.github.littlesurvival.dto.response.BlogClassListResponse
import io.github.littlesurvival.dto.response.BlogClassResponse
import io.github.littlesurvival.dto.response.BlogCommentFormResponse
import io.github.littlesurvival.dto.response.BlogCommentResponse
import io.github.littlesurvival.dto.response.BlogFormResponse
import io.github.littlesurvival.dto.response.BlogPasswordResponse
import io.github.littlesurvival.dto.response.BlogWriteResponse
import io.github.littlesurvival.dto.response.DeleteBlogClassResponse
import io.github.littlesurvival.dto.response.SpaceCommentResponse
import io.github.littlesurvival.dto.value.BlogClassId
import io.github.littlesurvival.dto.value.BlogCommentId
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.repository.userspace.AlbumRepository

interface BlogRepository {
    val albums: AlbumRepository

    suspend fun fetchBlogPage(blogId: BlogId, userId: UserId? = null, page: Int = 1): YamiboResult<BlogPage>
    fun getCachedBlogPage(blogId: BlogId, userId: UserId? = null, page: Int = 1): BlogPage?
    fun clearCachedBlog(blogId: BlogId)
    suspend fun unlockBlog(blogId: BlogId, password: String, hash: FormHash): YamiboResult<BlogPasswordResponse>

    suspend fun fetchMyBlogs(classId: BlogClassId?, page: Int): YamiboResult<UserSpaceBlogPage>
    suspend fun fetchBlogForm(blogId: BlogId?): YamiboResult<BlogFormResponse>
    suspend fun createBlog(payload: CreateBlogPayload): YamiboResult<BlogWriteResponse>
    suspend fun updateBlog(blogId: BlogId, payload: UpdateBlogPayload): YamiboResult<BlogWriteResponse>
    suspend fun deleteBlog(blogId: BlogId, hash: FormHash): YamiboResult<BlogWriteResponse>

    suspend fun fetchClasses(): YamiboResult<BlogClassListResponse>
    suspend fun saveClass(classId: BlogClassId?, name: String, hash: FormHash): YamiboResult<BlogClassResponse>
    suspend fun deleteClass(classId: BlogClassId, hash: FormHash): YamiboResult<DeleteBlogClassResponse>

    suspend fun postBlogComment(
        blogId: BlogId,
        message: String,
        formHash: FormHash,
        replyTo: BlogCommentId? = null,
    ): YamiboResult<BlogCommentResponse>

    suspend fun fetchCommentForm(blogId: BlogId, commentId: BlogCommentId): YamiboResult<BlogCommentFormResponse>
    suspend fun editComment(form: BlogCommentFormResponse, message: String): YamiboResult<BlogCommentResponse>
    suspend fun deleteComment(blogId: BlogId, commentId: BlogCommentId, hash: FormHash): YamiboResult<BlogCommentResponse>

    suspend fun postSpaceComment(
        target: SpaceCommentTarget,
        message: String,
        hash: FormHash,
        replyTo: BlogCommentId? = null,
    ): YamiboResult<SpaceCommentResponse>
}
