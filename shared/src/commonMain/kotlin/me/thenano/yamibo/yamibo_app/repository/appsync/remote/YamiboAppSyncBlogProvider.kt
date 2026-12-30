package me.thenano.yamibo.yamibo_app.repository.appsync.remote

import com.fleeksoft.ksoup.Ksoup
import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.BlogClassSelection
import io.github.littlesurvival.dto.value.BlogClassId
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.rest.home.space.blog.BlogDetailQuery
import io.github.littlesurvival.rest.home.space.blog.BlogListQuery
import io.github.littlesurvival.rest.home.spacecp.blog.BlogWriteResponse
import io.github.littlesurvival.rest.home.spacecp.blog.CreatePrivateBlogRequest
import io.github.littlesurvival.rest.home.spacecp.blog.DeleteBlogQuery
import io.github.littlesurvival.rest.home.spacecp.blog.DeleteBlogRequest
import io.github.littlesurvival.rest.home.spacecp.blog.EditBlogQuery
import io.github.littlesurvival.rest.home.spacecp.blog.UpdatePrivateBlogRequest
import io.github.littlesurvival.rest.model.RestViewer
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import me.thenano.yamibo.yamibo_app.model.page.BlogPage
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceBlogPage
import me.thenano.yamibo.yamibo_app.repository.appsync.model.AppSyncCloudResult
import me.thenano.yamibo.yamibo_app.repository.rest.isLoginRequired
import me.thenano.yamibo.yamibo_app.repository.rest.isMaintenance
import me.thenano.yamibo.yamibo_app.repository.rest.toBlogList
import me.thenano.yamibo.yamibo_app.repository.rest.toBlogPage
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

class YamiboAppSyncBlogProvider(
    private val cookieStore: CookieStore,
    private val yamiboClient: YamiboClient,
    private val currentUid: () -> Int,
) : AppSyncBlogProvider {
    override suspend fun fetchMyBlogs(
        blogClassId: BlogClassId?,
        page: Int,
    ): AppSyncCloudResult<UserSpaceBlogPage> = withSession { uid ->
        yamiboClient.home.space.blog.get(BlogListQuery(classId = blogClassId, page = page)).mapResult { response ->
            when {
                !response.viewer.matches(uid) -> AppSyncCloudResult.NotLoggedIn
                response.blogs.any { it.author.uid.value != uid } ->
                    AppSyncCloudResult.NoPermission("Unexpected blog owner")
                else -> AppSyncCloudResult.VerifiedSuccess(response.toBlogList())
            }
        }
    }

    override suspend fun fetchBlog(blogId: BlogId): AppSyncCloudResult<BlogPage> = withSession { uid ->
        yamiboClient.home.space.blog.get(BlogDetailQuery(blogId)).mapResult { response ->
            when {
                !response.viewer.matches(uid) -> AppSyncCloudResult.NotLoggedIn
                response.blog.author.uid.value != uid || response.blog.blogid != blogId ->
                    AppSyncCloudResult.NoPermission("Unexpected blog identity")
                else -> AppSyncCloudResult.VerifiedSuccess(response.toBlogPage())
            }
        }
    }

    override suspend fun submitBlog(
        request: AppSyncBlogWriteRequest,
    ): AppSyncCloudResult<AppSyncPostAcknowledgement> = withSession { uid ->
        val api = yamiboClient.home.spacecp.blog
        val selection = when (val source = request.classSelection) {
            is AppSyncBlogClassSelection.Existing -> BlogClassSelection.Existing(source.classId)
            is AppSyncBlogClassSelection.Create -> BlogClassSelection.Create(source.className)
        }
        val result = if (request.blogId == null) {
            api.post(CreatePrivateBlogRequest(request.formHash, request.title, request.message, selection))
        } else {
            api.post(
                EditBlogQuery(request.blogId),
                UpdatePrivateBlogRequest(request.formHash, request.title, request.message, selection),
            )
        }
        result.mapResult { response ->
            response.acknowledge(request.blogId) { findCreatedBlog(request, uid) }
        }
    }

    override suspend fun deleteBlog(
        request: AppSyncBlogDeleteRequest,
    ): AppSyncCloudResult<AppSyncPostAcknowledgement> = withSession {
        yamiboClient.home.spacecp.blog.post(
            DeleteBlogQuery(request.blogId),
            DeleteBlogRequest(request.formHash),
        ).mapResult { it.acknowledge(request.blogId) }
    }

    private suspend fun BlogWriteResponse.acknowledge(
        expected: BlogId?,
        discover: suspend () -> BlogId? = { null },
    ): AppSyncCloudResult<AppSyncPostAcknowledgement> {
        val returned = identifiers.blogid?.takeIf { it.value > 0 }
        if (operation != "blog" || messageCode != "do_success" ||
            (expected != null && returned != null && expected != returned)
        ) {
            return AppSyncCloudResult.AcknowledgedButUnverified(message, "Unexpected blog acknowledgement")
        }
        val id = expected ?: returned ?: discover()
            ?: return AppSyncCloudResult.AcknowledgedButUnverified(message, "Could not identify one created blog")
        return AppSyncCloudResult.VerifiedSuccess(AppSyncPostAcknowledgement(message, listOf(id)))
    }

    /** A create can return an empty identifiers array. Reconcile by reading, never by posting again. */
    private suspend fun findCreatedBlog(request: AppSyncBlogWriteRequest, uid: Int): BlogId? {
        val api = yamiboClient.home.space.blog
        val selection = request.classSelection
        val existing = (selection as? AppSyncBlogClassSelection.Existing)?.classId
        val page = (api.get(BlogListQuery(classId = existing)) as? YamiboResult.Success)?.value ?: return null
        if (!page.viewer.matches(uid)) return null
        val classId = when (selection) {
            is AppSyncBlogClassSelection.Existing -> selection.classId
            is AppSyncBlogClassSelection.Create -> page.classes.singleOrNull { it.name == selection.className }?.classid
                ?: return null
        }
        val expected = Ksoup.parseBodyFragment(request.message).body().text()
        var match: BlogId? = null
        for (entry in page.blogs) {
            if (entry.author.uid.value != uid || entry.privacy != PRIVATE_BLOG || entry.classid != classId ||
                entry.subject != request.title || entry.blogid.value <= 0
            ) continue
            val detail = (api.get(BlogDetailQuery(entry.blogid)) as? YamiboResult.Success)?.value ?: return null
            val blog = detail.blog
            if (!detail.viewer.matches(uid) || blog.author.uid.value != uid || blog.blogid != entry.blogid ||
                blog.privacy != PRIVATE_BLOG || blog.blogClass.classid != classId || blog.subject != request.title
            ) return null
            if (Ksoup.parseBodyFragment(blog.messageHtml).body().text() != expected) continue
            if (match != null) return null
            match = blog.blogid
        }
        return match
    }

    private fun RestViewer.matches(expectedUid: Int) = isLoggedIn && uid.value == expectedUid

    private suspend fun <T> withSession(
        operation: suspend (Int) -> AppSyncCloudResult<T>,
    ): AppSyncCloudResult<T> {
        val revision = UserStore.accountRevision
        val uid = currentUid()
        if (uid <= 0) return AppSyncCloudResult.NotLoggedIn
        return try {
            yamiboClient.setCookie(cookieStore.load().orEmpty())
            if (revision != UserStore.accountRevision) return AppSyncCloudResult.NotLoggedIn
            val result = operation(uid)
            if (revision == UserStore.accountRevision && currentUid() == uid) result else AppSyncCloudResult.NotLoggedIn
        } catch (error: CancellationException) {
            throw error
        } catch (_: IllegalArgumentException) {
            AppSyncCloudResult.ValidationFailed("Invalid blog request", markerPresent = false)
        } catch (error: Exception) {
            AppSyncCloudResult.UnknownFailed(error::class.simpleName.orEmpty())
        }
    }

    private inline fun <T, R> YamiboResult<T>.mapResult(
        transform: (T) -> AppSyncCloudResult<R>,
    ): AppSyncCloudResult<R> = when (this) {
        is YamiboResult.Success -> transform(value)
        is YamiboResult.ApiFailure -> when {
            isLoginRequired -> AppSyncCloudResult.NotLoggedIn
            isMaintenance -> AppSyncCloudResult.Maintenance
            code == "submit_invalid" -> AppSyncCloudResult.FormExpired(reason)
            code == "blog_not_found" -> AppSyncCloudResult.NotFound
            statusCode == 403 -> AppSyncCloudResult.NoPermission(reason)
            else -> AppSyncCloudResult.HttpFailed(statusCode, reason, bodyPreview = null)
        }
        is YamiboResult.WafChallenge -> AppSyncCloudResult.NetworkFailed(message())
        is YamiboResult.Failure -> when (val cause = exception) {
            null -> AppSyncCloudResult.ParseFailed(reason)
            is CancellationException -> throw cause
            is HttpRequestTimeoutException -> AppSyncCloudResult.Timeout(reason)
            else -> if (cause::class.simpleName.orEmpty().contains("Timeout", ignoreCase = true)) {
                AppSyncCloudResult.Timeout(reason)
            } else {
                AppSyncCloudResult.NetworkFailed(reason)
            }
        }
    }

    private companion object {
        const val PRIVATE_BLOG = 3
    }
}
