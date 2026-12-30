package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.SearchId
import kotlinx.coroutines.flow.StateFlow
import me.thenano.yamibo.yamibo_app.model.page.AddFavoriteResult
import me.thenano.yamibo.yamibo_app.model.page.FilterType
import me.thenano.yamibo.yamibo_app.model.page.ForumPage
import me.thenano.yamibo.yamibo_app.model.page.HomePage
import me.thenano.yamibo.yamibo_app.model.page.OrderType
import me.thenano.yamibo.yamibo_app.model.page.SearchPage
import me.thenano.yamibo.yamibo_app.repository.forum.SmartComicCatalog

interface ForumRepository {
    val smartComics: SmartComicCatalog
    val favoriteForums: StateFlow<Map<ForumId, FavoriteId?>>

    suspend fun fetchHomePage(): YamiboResult<HomePage>
    suspend fun fetchForum(
        fid: ForumId,
        page: Int = 1,
        filterType: FilterType? = null,
        orderType: OrderType? = null,
    ): YamiboResult<ForumPage>
    suspend fun fetchSearch(
        query: String,
        forumId: ForumId? = null,
        formHash: FormHash
    ): YamiboResult<SearchPage>

    suspend fun fetchSearchById(
        query: String,
        searchId: SearchId,
        page: Int = 1
    ): YamiboResult<SearchPage>

    suspend fun addFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<AddFavoriteResult>
    suspend fun removeFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<String>

    fun getCachedHomePage(): HomePage?
    fun getCachedForumPage(
        fid: ForumId,
        page: Int = 1,
        filterType: FilterType? = null,
        orderType: OrderType? = null,
    ): ForumPage?
}
