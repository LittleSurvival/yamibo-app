package me.thenano.yamibo.yamibo_app.store.forum

import io.github.littlesurvival.dto.response.ShelfReceipt
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.ForumId
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

interface ForumFavoriteStore {
    val favorites: StateFlow<Map<ForumId, FavoriteId?>>

    /** An unacknowledged batch and its expected receipt must survive a restart together. */
    @Serializable
    data class ShelfDelivery(val receipt: ShelfReceipt, val pendingBatch: String? = null)

    fun shelfDelivery(account: String): ShelfDelivery?
    fun saveShelfDelivery(account: String, delivery: ShelfDelivery?): Boolean

    suspend fun replaceMembership(forumIds: Set<ForumId>)
    suspend fun upsert(forumId: ForumId, favoriteId: FavoriteId?)
    suspend fun remove(forumId: ForumId)
    suspend fun clear()

    /** The site can save portal articles but has no article list. Keep only IDs, scoped by member. */
    fun readArticleIds(uid: Int): Map<Int, Int>
    fun saveArticleIds(uid: Int, ids: Map<Int, Int>)
}

@Serializable
internal data class StoredForumFavorite(
    val forumId: Int,
    val favoriteId: Int? = null,
)

internal object ForumFavoriteStoreCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun articleIds(value: String?): Map<Int, Int> = value?.let {
        runCatching { json.decodeFromString<Map<Int, Int>>(it) }.getOrDefault(emptyMap())
    }.orEmpty()

    fun encodeArticleIds(ids: Map<Int, Int>) = json.encodeToString(ids)

    fun encode(favorites: Map<ForumId, FavoriteId?>): String = json.encodeToString(
        favorites.map { (forumId, favoriteId) ->
            StoredForumFavorite(forumId.value, favoriteId?.value)
        },
    )

    fun decode(value: String?): Map<ForumId, FavoriteId?> {
        if (value.isNullOrBlank()) return emptyMap()
        return runCatching {
            json.decodeFromString<List<StoredForumFavorite>>(value).associate { entry ->
                ForumId(entry.forumId) to entry.favoriteId?.let(::FavoriteId)
            }
        }.getOrDefault(emptyMap())
    }
}
