package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Tags
import io.github.littlesurvival.dto.page.TagIndexPage
import io.github.littlesurvival.dto.page.TagPage
import io.github.littlesurvival.dto.query.TagNameQuery
import io.github.littlesurvival.dto.query.TagQuery
import io.github.littlesurvival.dto.response.TagCountResponse
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId

interface TagRepository {
    suspend fun fetchIndex(): YamiboResult<TagIndexPage>
    suspend fun fetchTag(query: TagNameQuery): YamiboResult<TagPage>
    suspend fun fetchTag(query: TagQuery): YamiboResult<TagPage>
    suspend fun fetchCount(id: TagId): YamiboResult<TagCountResponse>
    suspend fun fetchTagPage(tagId: TagId, page: Int = 1, refresh: Boolean = false): YamiboResult<TagPage>
    suspend fun fetchExtractTags(tid: ThreadId): YamiboResult<Tags>

    fun getCachedTagPage(tagId: TagId, page: Int = 1): TagPage?
}
