package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.ForumPage
import io.github.littlesurvival.dto.page.HomePage
import io.github.littlesurvival.dto.page.SearchPage
import io.github.littlesurvival.dto.query.ForumOrder
import io.github.littlesurvival.dto.response.FavoriteResponse
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumFilterTypeId
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.SearchId
import kotlinx.coroutines.flow.StateFlow
import me.thenano.yamibo.yamibo_app.repository.forum.SmartComicCatalog

interface ForumRepository {
    val smartComics: SmartComicCatalog
    val favoriteForums: StateFlow<Map<ForumId, FavoriteId?>>

    suspend fun fetchHomePage(): YamiboResult<HomePage>
    suspend fun fetchForum(
        fid: ForumId,
        page: Int = 1,
        filterType: ForumFilterTypeId? = null,
        orderType: ForumOrder? = null,
    ): YamiboResult<ForumPage>
    suspend fun fetchSearch(
        query: String,
        forumId: ForumId? = null,
        formHash: FormHash
    ): YamiboResult<SearchPage>

    suspend fun fetchSearchById(
        searchId: SearchId,
        page: Int = 1
    ): YamiboResult<SearchPage>

    suspend fun addFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<FavoriteResponse>
    suspend fun removeFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<String>

    fun getCachedHomePage(): HomePage?
    fun getCachedForumPage(
        fid: ForumId,
        page: Int = 1,
        filterType: ForumFilterTypeId? = null,
        orderType: ForumOrder? = null,
    ): ForumPage?
}
