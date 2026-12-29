package me.thenano.yamibo.yamibo_app.repository.tag

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.Tags
import io.github.littlesurvival.dto.page.TagPage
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

    override suspend fun fetchTagPage(tagId: TagId, page: Int, refresh: Boolean): YamiboResult<TagPage> {
        if (tagId.value <= 0 || page < 1) return invalidRequest()
        val session = cookieStore.load().orEmpty()
        yamiboClient.setNativeCookies(session)
        val result = yamiboClient.misc.tag.get(TagQuery(tagId, TagContentType.Threads, page))
        val scope = readerAccessScope(session)
        if (scope != readerAccessScope(cookieStore.load().orEmpty())) return loginRequired()
        if (result is YamiboResult.Success) {
            val data = result.value
            if (data.tag.id != tagId) return invalidRequest()
            if (refresh) tagCache.removeByPrefix(tagPagePrefix(tagId, scope))
            tagCache.set(tagPageKey(tagId, data.pagination?.page ?: page, scope), data)
        }
        return result
    }

    override suspend fun fetchExtractTags(tid: ThreadId): YamiboResult<Tags> {
        yamiboClient.setNativeCookies(cookieStore.load().orEmpty())
        if (tid.value <= 0) return invalidRequest()
        return yamiboClient.forum.viewthread.get(ThreadQuery(tid)).mapSuccess { it.thread.tags }
    }

    override fun getCachedTagPage(tagId: TagId, page: Int): TagPage? =
        tagCache.get(tagPageKey(tagId, page))

    private fun tagPagePrefix(tagId: TagId, scope: String) = "${tagId.value}_${scope}_"

    private fun tagPageKey(tagId: TagId, page: Int, scope: String = readerAccessScope(cookieStore.load().orEmpty())) =
        tagPagePrefix(tagId, scope) + page
}
