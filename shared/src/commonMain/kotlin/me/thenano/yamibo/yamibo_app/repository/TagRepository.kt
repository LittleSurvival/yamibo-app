package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId
import me.thenano.yamibo.yamibo_app.model.Tags
import me.thenano.yamibo.yamibo_app.model.page.TagPage

interface TagRepository {
    suspend fun fetchTagPage(tagId: TagId, page: Int = 1): YamiboResult<TagPage>
    suspend fun fetchExtractTags(tid: ThreadId): YamiboResult<Tags>

    fun getCachedTagPage(tagId: TagId, page: Int = 1): TagPage?
    fun setCachedTagPage(tagId: TagId, page: Int, tagPage: TagPage)
    fun clearCachedTagPage(tagId: TagId)
}
