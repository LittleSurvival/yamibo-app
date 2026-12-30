package me.thenano.yamibo.yamibo_app.repository.rest

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import io.github.littlesurvival.rest.home.spacecp.favorite.AddFavoriteRequest
import io.github.littlesurvival.rest.home.spacecp.favorite.DeleteFavoriteQuery
import io.github.littlesurvival.rest.home.spacecp.favorite.DeleteFavoriteRequest
import io.github.littlesurvival.rest.home.spacecp.favorite.FavoriteTarget
import me.thenano.yamibo.yamibo_app.model.page.AddFavoriteResult
import me.thenano.yamibo.yamibo_app.model.page.FavoriteItem
import me.thenano.yamibo.yamibo_app.model.page.FavoritePage
import me.thenano.yamibo.yamibo_app.model.page.FavoriteType
import io.github.littlesurvival.rest.home.space.favorite.FavoriteType as NativeFavoriteType

internal suspend fun YamiboClient.loadFavorites(
    userId: UserId? = null,
    type: FavoriteType,
    page: Int,
): YamiboResult<FavoritePage> {
    if (page < 1) return invalidRequest()
    return home.space.favorite.get(NativeFavoriteType.valueOf(type.name), page).flatMapSuccess { data ->
        if (!data.viewer.isLoggedIn || (userId != null && data.viewer.uid != userId)) return@flatMapSuccess loginRequired()
        val items = data.items.map { FavoriteItem(it.name, it.url, it.favoriteId, it.targetId) }
        YamiboResult.Success(FavoritePage(type, items, data.pagination.toPageNav()))
    }
}

internal suspend fun YamiboClient.addThreadFavorite(tid: ThreadId, formHash: FormHash): YamiboResult<AddFavoriteResult> =
    if (tid.value <= 0) invalidRequest() else addNativeFavorite(FavoriteTarget.Thread(tid), formHash)

internal suspend fun YamiboClient.addForumFavorite(fid: ForumId, formHash: FormHash): YamiboResult<AddFavoriteResult> =
    if (fid.value <= 0) invalidRequest() else addNativeFavorite(FavoriteTarget.Forum(fid), formHash)

private suspend fun YamiboClient.addNativeFavorite(target: FavoriteTarget, hash: FormHash): YamiboResult<AddFavoriteResult> {
    if (hash.value.isBlank()) return invalidRequest()
    return home.spacecp.favorite.post(target, AddFavoriteRequest(hash)).mapSuccess {
        AddFavoriteResult(it.message, it.identifiers.favid)
    }
}

internal suspend fun YamiboClient.deleteFavorite(id: FavoriteId, hash: FormHash): YamiboResult<String> {
    if (id.value <= 0 || hash.value.isBlank()) return invalidRequest()
    return home.spacecp.favorite.post(DeleteFavoriteQuery(id), DeleteFavoriteRequest(hash)).mapSuccess { it.message }
}
