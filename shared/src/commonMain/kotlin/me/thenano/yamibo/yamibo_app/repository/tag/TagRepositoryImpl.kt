package me.thenano.yamibo.yamibo_app.repository.tag

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.rest.forum.viewthread.ViewThreadQuery
import io.github.littlesurvival.rest.misc.tag.TagContentType
import io.github.littlesurvival.rest.misc.tag.TagQuery
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.model.Tags
import me.thenano.yamibo.yamibo_app.model.ThreadSummary
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.page.TagPage
import me.thenano.yamibo.yamibo_app.repository.TagRepository
import me.thenano.yamibo.yamibo_app.repository.rest.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.rest.listedAuthor
import me.thenano.yamibo.yamibo_app.repository.rest.loginRequired
import me.thenano.yamibo.yamibo_app.repository.rest.readerText
import me.thenano.yamibo.yamibo_app.repository.rest.toPageNav
import me.thenano.yamibo.yamibo_app.repository.rest.toTags
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import kotlin.time.Duration.Companion.hours

class TagRepositoryImpl(
    private val cookieStore: CookieStore,
    private val yamiboClient: YamiboClient,
    diskCacheFactory: DiskCacheFactory,
    private val prepareSession: YamiboClient.(String) -> Unit,
) : TagRepository {
    private val tagCache = diskCacheFactory.create<TagPage>("tag_page", maxSize = 10, expiration = 24.hours)

    override suspend fun fetchTagPage(tagId: TagId, page: Int): YamiboResult<TagPage> {
        if (tagId.value <= 0 || page < 1) return invalidRequest()
        val session = cookieStore.load().orEmpty()
        yamiboClient.prepareSession(session)
        val result = yamiboClient.misc.tag.get(TagQuery(tagId, TagContentType.Threads, page)).mapSuccess { data ->
            TagPage(data.tag.tagname, data.content.threads.map { thread ->
                ThreadSummary(
                    tid = thread.tid,
                    title = thread.subject.readerText(),
                    fid = thread.fid,
                    url = thread.url,
                    author = listedAuthor(thread.authorid, thread.author),
                    replyCount = thread.replies,
                    viewCount = thread.views,
                    hasPoll = false,
                    lastUpdate = TimeInfo.parse(thread.lastpost.ifBlank { thread.dateline }),
                )
            }, data.pagination?.toPageNav())
        }
        val scope = readerAccessScope(session)
        if (scope != readerAccessScope(cookieStore.load().orEmpty())) return loginRequired()
        if (result is YamiboResult.Success) tagCache.set(tagPageKey(tagId, page, scope), result.value)
        return result
    }

    override suspend fun fetchExtractTags(tid: ThreadId): YamiboResult<Tags> {
        yamiboClient.prepareSession(cookieStore.load().orEmpty())
        if (tid.value <= 0) return invalidRequest()
        return yamiboClient.forum.viewthread.get(ViewThreadQuery(tid)).mapSuccess { it.thread.tags.toTags() }
    }

    override fun getCachedTagPage(tagId: TagId, page: Int): TagPage? =
        tagCache.get(tagPageKey(tagId, page))

    override fun setCachedTagPage(tagId: TagId, page: Int, tagPage: TagPage) {
        tagCache.set(tagPageKey(tagId, page), tagPage)
    }

    override fun clearCachedTagPage(tagId: TagId) {
        tagCache.removeByPrefix(tagPagePrefix(tagId))
    }

    private fun tagPagePrefix(tagId: TagId): String = "${tagId.value}_"

    private fun tagPageKey(tagId: TagId, page: Int, scope: String = readerAccessScope(cookieStore.load().orEmpty())) =
        "${tagPagePrefix(tagId)}${page}_$scope"
}
