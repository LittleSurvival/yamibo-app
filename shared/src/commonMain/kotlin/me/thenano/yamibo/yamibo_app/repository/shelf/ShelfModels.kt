package me.thenano.yamibo.yamibo_app.repository.shelf

import io.github.littlesurvival.rest.favorites.FavoriteCategory
import io.github.littlesurvival.rest.favorites.FavoriteCollection
import io.github.littlesurvival.rest.favorites.FavoriteItem
import kotlinx.serialization.Serializable

enum class ShelfResolution { KeepLocal, UseRemote }

data class ShelfSyncStatus(
    val conflicts: List<String> = emptyList(),
    val pending: Int = 0,
    val revision: String? = null,
    val errors: List<String> = emptyList(),
    val uploaded: Int = 0,
    val maxCategories: Int? = null,
    val importing: Boolean = false,
    val epoch: String? = null,
    val websiteCount: Int = 0,
    val categoryCount: Int = 0,
    val collectionCount: Int = 0,
    val unlinkedCount: Int = 0,
    val nextResetAt: Long = 0,
    val serialStatus: Map<Long, String> = emptyMap(),
    val checked: Int = 0,
    val updated: Int = 0,
    val skipped: Int = 0,
)

internal interface ShelfStore {
    suspend fun <T> transaction(block: ShelfTransaction.() -> T): T
}

internal interface ShelfTransaction {
    var state: String?
    val receipt: String?
    val dirty: Boolean
    val hasLegacy: Boolean
    fun recordReceipt(revision: String)
    fun read(): ShelfData
    fun readLegacy(): ShelfData
    fun replace(data: ShelfData)
    fun claim()
    fun clearDirty()
}

@Serializable
internal data class ShelfData(
    val categories: List<FavoriteCategory> = emptyList(),
    val collections: List<FavoriteCollection> = emptyList(),
    val items: List<FavoriteItem> = emptyList(),
    val errors: List<String> = emptyList(),
) {
    val hasLegacyData get() = categories.size > 1 || collections.isNotEmpty() || items.isNotEmpty() || errors.isNotEmpty()

    fun sorted() = copy(
        categories = categories.sortedWith(compareBy({ it.sort_order }, { it.id }))
            .mapIndexed { i, row -> row.copy(sort_order = i) },
        collections = collections.groupBy { it.parent_id }.entries.sortedBy { it.key }.flatMap { (_, rows) ->
            rows.sortedWith(compareBy({ it.sort_order }, { it.id })).mapIndexed { i, row -> row.copy(sort_order = i) }
        },
        items = items.sortedBy { it.id }.map { it.copy(container_ids = it.container_ids?.sorted()) },
    )
}
