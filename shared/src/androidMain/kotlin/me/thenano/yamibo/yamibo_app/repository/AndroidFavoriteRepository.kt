package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.model.page.FavoritePage
import me.thenano.yamibo.yamibo_app.model.page.FavoriteType
import me.thenano.yamibo.yamibo_app.repository.rest.deleteFavorite
import me.thenano.yamibo.yamibo_app.repository.rest.loadFavorites
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore

class AndroidFavoriteRepository(
    private val cookieStore: CookieStore,
    private val yamiboClient: YamiboClient
) : FavoriteRepository {
    override suspend fun fetchFavorites(
        userId: UserId?,
        type: FavoriteType,
        page: Int
    ): YamiboResult<FavoritePage> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return yamiboClient.loadFavorites(userId, type, page)
    }

    override suspend fun removeFavorite(
        favoriteId: FavoriteId,
        formHash: FormHash,
    ): YamiboResult<String> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return yamiboClient.deleteFavorite(favoriteId, formHash)
    }
}
