package me.thenano.yamibo.yamibo_app.store

import android.annotation.SuppressLint
import android.content.Context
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

class AndroidForumFavoriteStore(context: Context) : ForumFavoriteStore {
    private val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    private val mutex = Mutex()
    private val state = MutableStateFlow(ForumFavoriteStoreCodec.decode(prefs.getString(KEY_FAVORITES, null)))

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
        prefs.getString("shelf.$account", null)?.let { Json.decodeFromString<ShelfDelivery>(it) }

    @SuppressLint("ApplySharedPref")
    override fun saveShelfDelivery(account: String, delivery: ShelfDelivery?): Boolean {
        val edit = prefs.edit()
        if (delivery == null) edit.remove("shelf.$account")
        else edit.putString("shelf.$account", Json.encodeToString(delivery))
        return edit.commit()
    }

    override fun readArticleIds(uid: Int) = ForumFavoriteStoreCodec.articleIds(prefs.getString("article.$uid", null))

    override fun saveArticleIds(uid: Int, ids: Map<Int, Int>) {
        val value = ForumFavoriteStoreCodec.encodeArticleIds(ids)
        prefs.edit().putString("article.$uid", value).apply()
    }

    override suspend fun clear() = mutex.withLock {
        state.value = emptyMap()
        prefs.edit().remove(KEY_FAVORITES).apply()
    }

    private suspend fun mutate(transform: (Map<ForumId, FavoriteId?>) -> Map<ForumId, FavoriteId?>) = mutex.withLock {
        val updated = transform(state.value)
        state.value = updated
        prefs.edit().putString(KEY_FAVORITES, ForumFavoriteStoreCodec.encode(updated)).apply()
    }

    private companion object {
        const val PREF_NAME = "forum_favorite_store"
        const val KEY_FAVORITES = "favorites"
    }
}
