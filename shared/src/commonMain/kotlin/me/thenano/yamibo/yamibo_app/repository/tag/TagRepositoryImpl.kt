package me.thenano.yamibo.yamibo_app.repository.tag

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Tags
import io.github.littlesurvival.dto.page.TagPage
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.repository.TagRepository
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
        yamiboClient.prepareSession(cookieStore.load().orEmpty())
        val result = yamiboClient.fetchTagPageById(tagId, page)
        if (result is YamiboResult.Success) {
            setCachedTagPage(tagId, page, result.value)
        }
        return result
    }

    override suspend fun fetchExtractTags(tid: ThreadId): YamiboResult<Tags> {
        yamiboClient.prepareSession(cookieStore.load().orEmpty())
        return yamiboClient.fetchExtractTagsInThreadById(tid)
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

    private fun tagPageKey(tagId: TagId, page: Int): String = "${tagPagePrefix(tagId)}$page"
}
