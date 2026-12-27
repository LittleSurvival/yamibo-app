package me.thenano.yamibo.yamibo_app.repository.appsync.remote

import io.github.littlesurvival.dto.model.BlogClassSelection
import io.github.littlesurvival.dto.model.ListPagination
import io.github.littlesurvival.dto.page.BlogPage
import io.github.littlesurvival.dto.page.UserSpaceBlogPage
import io.github.littlesurvival.dto.response.BlogWriteResponse
import io.github.littlesurvival.dto.value.BlogClassId
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.FormHash
import me.thenano.yamibo.yamibo_app.repository.appsync.model.AppSyncCloudResult

interface AppSyncBlogProvider {
    suspend fun fetchMyBlogs(
        blogClassId: BlogClassId? = null,
        page: Int = 1,
    ): AppSyncCloudResult<UserSpaceBlogPage>

    suspend fun fetchBlog(blogId: BlogId): AppSyncCloudResult<BlogPage>

    suspend fun submitBlog(
        blogId: BlogId?,
        title: String,
        message: String,
        classSelection: BlogClassSelection,
        formHash: FormHash,
    ): AppSyncCloudResult<BlogWriteResponse>

    suspend fun deleteBlog(
        blogId: BlogId,
        formHash: FormHash,
    ): AppSyncCloudResult<BlogWriteResponse>
}

internal fun ListPagination.nextBlogPage(requestedPage: Int): Int? {
    val current = page.coerceAtLeast(1)
    val last = totalPages ?: total?.takeIf { pageSize > 0 }?.let { if (it <= 0) 1 else (it - 1) / pageSize + 1 }
    val next = when {
        hasMore ?: (last != null && current < last) -> current + 1
        last != null && requestedPage < last -> requestedPage + 1
        else -> return null
    }
    return next.takeIf { it > requestedPage }
}
