package me.thenano.yamibo.yamibo_app.repository.tag

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.Tags
import io.github.littlesurvival.dto.page.TagPage
import io.github.littlesurvival.dto.query.TagNameQuery
import io.github.littlesurvival.dto.response.TagCountResponse
import io.github.littlesurvival.dto.query.TagContentType
import io.github.littlesurvival.dto.query.TagQuery
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.repository.TagRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies
import kotlin.time.Duration.Companion.hours

class TagRepositoryImpl(
    private val cookieStore: CookieStore,
    private val yamiboClient: YamiboClient,
    diskCacheFactory: DiskCacheFactory,
) : TagRepository {
    private val tagCache = diskCacheFactory.create<TagPage>("tag_page", maxSize = 10, expiration = 24.hours)

    private suspend fun <T> request(block: suspend () -> YamiboResult<T>): YamiboResult<T> {
        val session = cookieStore.load().orEmpty()
        yamiboClient.setNativeCookies(session)
        val result = block()
        if (readerAccessScope(session) != readerAccessScope(cookieStore.load().orEmpty())) return loginRequired()
        return result
    }

    override suspend fun fetchIndex() = request { yamiboClient.misc.tag.index() }

    override suspend fun fetchTag(query: TagNameQuery) = request { yamiboClient.misc.tag.get(query) }

    override suspend fun fetchTag(query: TagQuery): YamiboResult<TagPage> {
        if (query.tagId.value <= 0 || query.page < 1) return invalidRequest()
        val result = request { yamiboClient.misc.tag.get(query) }
        if (result is YamiboResult.Success && result.value.tag.id != query.tagId) return invalidRequest()
        return result
    }

    override suspend fun fetchCount(id: TagId): YamiboResult<TagCountResponse> {
        if (id.value <= 0) return invalidRequest()
        val result = request { yamiboClient.misc.tag.count(id) }
        if (result is YamiboResult.Success && result.value.tagId != id) return invalidRequest()
        return result
    }

    override suspend fun fetchTagPage(tagId: TagId, page: Int, refresh: Boolean): YamiboResult<TagPage> {
        val scope = readerAccessScope(cookieStore.load().orEmpty())
        val result = fetchTag(TagQuery(tagId, TagContentType.Threads, page))
        if (result is YamiboResult.Success) {
            val data = result.value
            if (refresh) tagCache.removeByPrefix(tagPagePrefix(tagId, scope))
            tagCache.set(tagPageKey(tagId, data.pagination?.page ?: page, scope), data)
        }
        return result
    }

    override suspend fun fetchExtractTags(tid: ThreadId): YamiboResult<Tags> {
        if (tid.value <= 0) return invalidRequest()
        return request { yamiboClient.forum.viewthread.get(ThreadQuery(tid)) }.mapSuccess { it.thread.tags }
    }

    override fun getCachedTagPage(tagId: TagId, page: Int): TagPage? =
        tagCache.get(tagPageKey(tagId, page))

    private fun tagPagePrefix(tagId: TagId, scope: String) = "${tagId.value}_${scope}_"

    private fun tagPageKey(tagId: TagId, page: Int, scope: String = readerAccessScope(cookieStore.load().orEmpty())) =
        tagPagePrefix(tagId, scope) + page
}
