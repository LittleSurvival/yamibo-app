package me.thenano.yamibo.yamibo_app.repository.favorite

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.FavoriteType
import io.github.littlesurvival.dto.page.FavoritePage
import io.github.littlesurvival.dto.payload.DeleteFavoritePayload
import io.github.littlesurvival.dto.query.DeleteFavoriteQuery
import io.github.littlesurvival.dto.query.DeleteFavoriteTargetQuery
import io.github.littlesurvival.dto.query.FavoriteQuery
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.repository.FavoriteRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

class FavoriteRepositoryImpl(
    private val cookieStore: CookieStore,
    private val yamiboClient: YamiboClient
) : FavoriteRepository {
    override suspend fun fetchFavorites(
        userId: UserId?,
        type: FavoriteType,
        page: Int
    ): YamiboResult<FavoritePage> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        if (page < 1) return invalidRequest()
        return yamiboClient.home.space.favorite.get(FavoriteQuery(type, page)).flatMapSuccess { data ->
            when {
                !data.viewer.isLoggedIn || (userId != null && data.viewer.uid != userId) -> loginRequired()
                data.type != type || data.pagination.page != page -> invalidRequest()
                else -> YamiboResult.Success(data)
            }
        }
    }

    override suspend fun removeFavorite(
        threadId: ThreadId,
        favoriteId: FavoriteId?,
        formHash: FormHash,
    ): YamiboResult<String> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        if (threadId.value <= 0 || formHash.value.isBlank() || (favoriteId != null && favoriteId.value <= 0)) {
            return invalidRequest()
        }
        val favorites = yamiboClient.home.spacecp.favorite
        val payload = DeleteFavoritePayload(formHash)
        val result = if (favoriteId != null) {
            favorites.post(DeleteFavoriteQuery(favoriteId), payload)
        } else {
            favorites.post(DeleteFavoriteTargetQuery(FavoriteTarget.Thread(threadId)), payload)
        }
        return result.mapSuccess { it.message }
    }
}
