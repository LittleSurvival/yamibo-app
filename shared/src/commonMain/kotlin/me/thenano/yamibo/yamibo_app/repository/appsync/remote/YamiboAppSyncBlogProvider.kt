package me.thenano.yamibo.yamibo_app.repository.appsync.remote

import com.fleeksoft.ksoup.Ksoup
import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.BlogClassSelection
import io.github.littlesurvival.dto.model.Viewer
import io.github.littlesurvival.dto.page.BlogPage
import io.github.littlesurvival.dto.page.UserSpaceBlogPage
import io.github.littlesurvival.dto.payload.CreatePrivateBlogPayload
import io.github.littlesurvival.dto.payload.DeleteBlogPayload
import io.github.littlesurvival.dto.payload.UpdatePrivateBlogPayload
import io.github.littlesurvival.dto.query.BlogDetailQuery
import io.github.littlesurvival.dto.query.BlogListQuery
import io.github.littlesurvival.dto.query.DeleteBlogQuery
import io.github.littlesurvival.dto.query.EditBlogQuery
import io.github.littlesurvival.dto.response.BlogWriteResponse
import io.github.littlesurvival.dto.value.BlogClassId
import io.github.littlesurvival.dto.value.BlogId
import io.github.littlesurvival.dto.value.FormHash
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import me.thenano.yamibo.yamibo_app.repository.appsync.model.AppSyncCloudResult
import me.thenano.yamibo.yamibo_app.repository.servernotice.isLoginRequired
import me.thenano.yamibo.yamibo_app.repository.servernotice.isMaintenance
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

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
                else -> AppSyncCloudResult.VerifiedSuccess(response)
            }
        }
    }

    override suspend fun fetchBlog(blogId: BlogId): AppSyncCloudResult<BlogPage> = withSession { uid ->
        yamiboClient.home.space.blog.get(BlogDetailQuery(blogId)).mapResult { response ->
            when {
                !response.viewer.matches(uid) -> AppSyncCloudResult.NotLoggedIn
                response.blog.author.uid.value != uid || response.blog.blogId != blogId ->
                    AppSyncCloudResult.NoPermission("Unexpected blog identity")
                else -> AppSyncCloudResult.VerifiedSuccess(response)
            }
        }
    }

    override suspend fun submitBlog(
        blogId: BlogId?,
        title: String,
        message: String,
        classSelection: BlogClassSelection,
        formHash: FormHash,
    ): AppSyncCloudResult<BlogWriteResponse> = withSession { uid ->
        val api = yamiboClient.home.spacecp.blog
        val result = if (blogId == null) {
            api.post(CreatePrivateBlogPayload(formHash, title, message, classSelection))
        } else {
            api.post(
                EditBlogQuery(blogId),
                UpdatePrivateBlogPayload(formHash, title, message, classSelection),
            )
        }
        result.mapResult { response ->
            response.acknowledge(blogId) { findCreatedBlog(uid, title, message, classSelection) }
        }
    }

    override suspend fun deleteBlog(
        blogId: BlogId,
        formHash: FormHash,
    ): AppSyncCloudResult<BlogWriteResponse> = withSession {
        yamiboClient.home.spacecp.blog.post(
            DeleteBlogQuery(blogId),
            DeleteBlogPayload(formHash),
        ).mapResult { it.acknowledge(blogId) }
    }

    private suspend fun BlogWriteResponse.acknowledge(
        expected: BlogId?,
        discover: suspend () -> BlogId? = { null },
    ): AppSyncCloudResult<BlogWriteResponse> {
        val returned = blogId?.takeIf { it.value > 0 }
        if (operation != "blog" || messageCode != "do_success" ||
            (expected != null && returned != null && expected != returned)
        ) {
            return AppSyncCloudResult.AcknowledgedButUnverified(message, "Unexpected blog acknowledgement")
        }
        val id = expected ?: returned ?: discover()
            ?: return AppSyncCloudResult.AcknowledgedButUnverified(message, "Could not identify one created blog")
        return AppSyncCloudResult.VerifiedSuccess(copy(blogId = id))
    }

    /** A create can return an empty identifiers array. Reconcile by reading, never by posting again. */
    private suspend fun findCreatedBlog(
        uid: Int,
        title: String,
        message: String,
        selection: BlogClassSelection,
    ): BlogId? {
        val api = yamiboClient.home.space.blog
        val existing = (selection as? BlogClassSelection.Existing)?.classId
        val page = (api.get(BlogListQuery(classId = existing)) as? YamiboResult.Success)?.value ?: return null
        if (!page.viewer.matches(uid)) return null
        val classId = when (selection) {
            is BlogClassSelection.Existing -> selection.classId
            is BlogClassSelection.Create -> page.classes.singleOrNull { it.name == selection.className }?.classId
                ?: return null
        }
        val expected = Ksoup.parseBodyFragment(message).body().text()
        var match: BlogId? = null
        for (entry in page.blogs) {
            if (entry.author.uid.value != uid || entry.privacy != PRIVATE_BLOG || entry.classId != classId ||
                entry.title != title || entry.blogId.value <= 0
            ) continue
            val detail = (api.get(BlogDetailQuery(entry.blogId)) as? YamiboResult.Success)?.value ?: return null
            val blog = detail.blog
            if (!detail.viewer.matches(uid) || blog.author.uid.value != uid || blog.blogId != entry.blogId ||
                blog.privacy != PRIVATE_BLOG || blog.blogClass.classId != classId || blog.title != title
            ) return null
            if (Ksoup.parseBodyFragment(blog.contentHtml).body().text() != expected) continue
            if (match != null) return null
            match = blog.blogId
        }
        return match
    }

    private fun Viewer.matches(expectedUid: Int) = isLoggedIn && uid.value == expectedUid

    private suspend fun <T> withSession(
        operation: suspend (Int) -> AppSyncCloudResult<T>,
    ): AppSyncCloudResult<T> {
        val revision = UserStore.accountRevision
        val uid = currentUid()
        if (uid <= 0) return AppSyncCloudResult.NotLoggedIn
        return try {
            yamiboClient.setNativeCookies(cookieStore.load().orEmpty())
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
