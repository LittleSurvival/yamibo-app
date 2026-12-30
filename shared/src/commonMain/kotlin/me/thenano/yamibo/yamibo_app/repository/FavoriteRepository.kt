package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.model.page.FavoritePage
import me.thenano.yamibo.yamibo_app.model.page.FavoriteType

interface FavoriteRepository {
    suspend fun fetchFavorites(
        userId: UserId? = null,
        type: FavoriteType = FavoriteType.Thread,
        page: Int = 1
    ): YamiboResult<FavoritePage>

    suspend fun removeFavorite(
        favoriteId: FavoriteId,
        formHash: FormHash,
    ): YamiboResult<String>
}
