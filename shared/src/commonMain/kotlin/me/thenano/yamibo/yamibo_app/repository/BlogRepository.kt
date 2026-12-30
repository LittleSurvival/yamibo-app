package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.model.page.BlogPage

interface BlogRepository {
    suspend fun fetchBlogPage(blogId: BlogId, userId: UserId? = null, page: Int = 1): YamiboResult<BlogPage>

    suspend fun postBlogComment(
        blogId: BlogId,
        message: String,
        formHash: FormHash
    ): YamiboResult<String>

    fun getCachedBlogPage(blogId: BlogId, userId: UserId? = null, page: Int = 1): BlogPage?
    fun clearCachedBlog(blogId: BlogId)
}
