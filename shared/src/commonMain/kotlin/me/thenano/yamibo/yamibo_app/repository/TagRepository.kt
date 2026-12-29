package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Tags
import io.github.littlesurvival.dto.page.TagPage
import io.github.littlesurvival.dto.value.TagId
import io.github.littlesurvival.dto.value.ThreadId

interface TagRepository {
    suspend fun fetchTagPage(tagId: TagId, page: Int = 1, refresh: Boolean = false): YamiboResult<TagPage>
    suspend fun fetchExtractTags(tid: ThreadId): YamiboResult<Tags>

    fun getCachedTagPage(tagId: TagId, page: Int = 1): TagPage?
}
