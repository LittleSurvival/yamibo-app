package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.FavoriteType
import io.github.littlesurvival.dto.page.FavoritePage
import io.github.littlesurvival.dto.payload.EditFavoritePayload
import io.github.littlesurvival.dto.payload.FavoritePayload
import io.github.littlesurvival.dto.query.AddFavoriteQuery
import io.github.littlesurvival.dto.response.FavoriteResponse
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId

interface FavoriteRepository {
    suspend fun fetchFavorites(
        userId: UserId? = null,
        type: FavoriteType = FavoriteType.Thread,
        page: Int = 1
    ): YamiboResult<FavoritePage>

    fun articleIds(userId: UserId): Map<Int, Int>

    suspend fun addFavorite(userId: UserId, query: AddFavoriteQuery, payload: FavoritePayload): YamiboResult<FavoriteResponse>
    suspend fun editFavorite(id: FavoriteId, payload: EditFavoritePayload): YamiboResult<FavoriteResponse>
    suspend fun deleteFavorite(
        userId: UserId,
        target: FavoriteTarget.Writable,
        favoriteId: FavoriteId?,
        formHash: FormHash,
    ): YamiboResult<FavoriteResponse>

    suspend fun removeFavorite(
        threadId: ThreadId,
        favoriteId: FavoriteId?,
        formHash: FormHash,
    ): YamiboResult<String>
}
