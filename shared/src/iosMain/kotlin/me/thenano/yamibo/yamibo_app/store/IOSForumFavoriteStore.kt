package me.thenano.yamibo.yamibo_app.store

import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.ForumId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore.ShelfDelivery
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStoreCodec
import platform.Foundation.NSUserDefaults

class IOSForumFavoriteStore : ForumFavoriteStore {
    private val defaults = NSUserDefaults.standardUserDefaults
    private val mutex = Mutex()
    private val state = MutableStateFlow(ForumFavoriteStoreCodec.decode(defaults.stringForKey(KEY_FAVORITES)))

    override val favorites: StateFlow<Map<ForumId, FavoriteId?>> = state

    override suspend fun replaceMembership(forumIds: Set<ForumId>) {
        mutate { current -> forumIds.associateWith { current[it] } }
    }

    override suspend fun upsert(forumId: ForumId, favoriteId: FavoriteId?) {
        mutate { current -> current + (forumId to favoriteId) }
    }

    override suspend fun remove(forumId: ForumId) {
        mutate { current -> current - forumId }
    }

    override fun shelfDelivery(account: String): ShelfDelivery? =
        defaults.stringForKey("forum_favorite_store.shelf.$account")?.let { Json.decodeFromString<ShelfDelivery>(it) }

    override fun saveShelfDelivery(account: String, delivery: ShelfDelivery?): Boolean {
        val key = "forum_favorite_store.shelf.$account"
        if (delivery == null) defaults.removeObjectForKey(key)
        else defaults.setObject(Json.encodeToString(delivery), forKey = key)
        return defaults.stringForKey(key) == delivery?.let { Json.encodeToString(it) }
    }

    override fun readArticleIds(uid: Int) = ForumFavoriteStoreCodec.articleIds(defaults.stringForKey("forum_favorite_store.article.$uid"))

    override fun saveArticleIds(uid: Int, ids: Map<Int, Int>) {
        val value = ForumFavoriteStoreCodec.encodeArticleIds(ids)
        defaults.setObject(value, forKey = "forum_favorite_store.article.$uid")
    }

    override suspend fun clear() = mutex.withLock {
        state.value = emptyMap()
        defaults.removeObjectForKey(KEY_FAVORITES)
    }

    private suspend fun mutate(transform: (Map<ForumId, FavoriteId?>) -> Map<ForumId, FavoriteId?>) = mutex.withLock {
        val updated = transform(state.value)
        state.value = updated
        defaults.setObject(ForumFavoriteStoreCodec.encode(updated), forKey = KEY_FAVORITES)
    }

    private companion object {
        const val KEY_FAVORITES = "forum_favorite_store.favorites"
    }
}
