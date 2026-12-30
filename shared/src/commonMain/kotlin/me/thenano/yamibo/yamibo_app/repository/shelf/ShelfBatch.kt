package me.thenano.yamibo.yamibo_app.repository.shelf

import io.github.littlesurvival.rest.favorites.FavoriteBatch
import io.github.littlesurvival.rest.favorites.FavoriteItem
import io.ktor.http.encodeURLParameter
import io.ktor.http.formUrlEncode
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.thenano.yamibo.yamibo_app.i18n.i18n

/** Predicted state is used only for three-way comparison after the receipt. The read cursor never advances here. */
@Serializable
internal data class ShelfFlight(val raw: String, val expected: ShelfData, val count: Int)

private fun operation(op: String, id: String, fields: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
    put("op", op)
    put("id", id)
    fields()
}

private fun FavoriteItem.changes(old: FavoriteItem?): List<JsonObject> = buildList {
    val row = this@changes
    fun JsonObjectBuilder.place() {
        put("container_ids", JsonArray(row.container_ids.orEmpty().map { JsonPrimitive(it) }))
        put("favorite_at_ms", row.favorite_at_ms)
    }
    val metadata = buildJsonObject {
        if (row.tid != null) {
            if (old == null || old.name != row.name) put("name", row.name)
            if (old == null || old.fid != row.fid) put("fid", row.fid)
            if (old == null || old.cover != row.cover) put("cover", row.cover)
            if (old?.cover_manual != row.cover_manual && (old != null || row.cover_manual)) put("cover_manual", row.cover_manual)
        } else if (old == null || old.title != row.title) put("title", row.title)
    }
    if (old == null) {
        add(operation("item.create", row.id) {
            put("type", row.type)
            when (row.type) {
                "ThreadNormal" -> put("tid", row.tid)
                "ThreadNovel" -> {
                    put("tid", row.tid)
                    put("author_id", row.author_id)
                }
                "TagManga" -> put("tag_id", row.tag_id)
                "RssSearch" -> {
                    put("query", row.query)
                    put("scope_fid", row.scope_fid)
                }
            }
            put("created_at_ms", row.created_at_ms)
            metadata.forEach { (key, value) -> put(key, value) }
            place()
        })
    } else {
        if (metadata.isNotEmpty()) add(operation("item.edit", row.id) {
            metadata.forEach { (key, value) -> put(key, value) }
        })
        if (old.container_ids != row.container_ids || old.favorite_at_ms != row.favorite_at_ms) {
            add(operation("item.place", row.id) { place() })
        }
    }
}

/** Keep each item's metadata and placement together, including across the byte/count boundary. */
internal fun ShelfData.plan(target: ShelfData, batch: FavoriteBatch, maxCategories: Int): ShelfFlight? {
    val ops = mutableListOf<JsonObject>()
    // Discuz uses an eight-character hex formhash. Budget the URL-encoded form including its envelope.
    // Encoded JSON is never shorter than its UTF-8 representation, so this also covers the plugin limit.
    var bytes = listOf("formhash" to "00000000", "batch" to batch.encode()).formUrlEncode().length
    val parents = categories.associateBy { it.id }.toMutableMap()
    val children = collections.associateBy { it.id }.toMutableMap()
    val books = items.associateBy { it.id }.toMutableMap()
    val newlyLinked = mutableSetOf<Long>()
    val wantedParents = target.categories.associateBy { it.id }
    val wantedChildren = target.collections.associateBy { it.id }
    val wantedBooks = target.items.associateBy { it.id }
    fun append(group: List<JsonObject>): Boolean {
        if (ops.size + group.size > 100) return false
        val commas = if (ops.isEmpty()) group.size - 1 else group.size
        val extra = group.sumOf { it.toString().encodeURLParameter(spaceToPlus = true).length } + commas * 3
        if (bytes + extra > 128 * 1024) {
            check(ops.isNotEmpty()) { i18n("單筆收藏超過書架批次大小限制") }
            return false
        }
        bytes += extra
        ops.addAll(group)
        return true
    }
    fun finish(): ShelfFlight? {
        if (ops.isEmpty()) return null
        // Adding one edition links pre-upgrade editions of the same thread in the same receipt.
        val expectedBooks = books.values.map { item ->
            if (!item.native_linked && item.tid in newlyLinked) item.copy(native_linked = true) else item
        }
        val expected = ShelfData(parents.values.toList(), children.values.toList(), expectedBooks).sorted()
        return ShelfFlight(batch.copy(ops = ops).encode(), expected, ops.size)
    }
    // Make room at quota without losing books that still need to be moved to a new category.
    if (parents.size + wantedParents.keys.count { it !in parents } > maxCategories) {
        for (id in parents.keys - wantedParents.keys) {
            if (!append(listOf(operation("container.delete", id) {
                    put("kind", "category")
                    put("move_to_default", true)
                }))) return finish()
            val removed = children.values.filter { it.parent_id == id }.mapTo(mutableSetOf()) { it.id }
            children.keys.removeAll(removed)
            removed += id
            parents.remove(id)
            for ((key, book) in books) {
                val locations = book.container_ids.orEmpty()
                if (locations.any { it in removed }) {
                    books[key] = book.copy(container_ids = ((locations - removed) + DEFAULT_SHELF_ID).distinct().sorted())
                }
            }
        }
    }
    for (row in target.categories) {
        val old = parents[row.id]
        if (old?.name == row.name) continue
        if (!append(listOf(operation(if (old == null) "container.create" else "container.edit", row.id) {
                put("kind", "category")
                put("name", row.name)
            }))) return finish()
        parents[row.id] = row.copy(sort_order = old?.sort_order ?: parents.size)
    }
    for (row in target.collections) {
        val old = children[row.id]
        if (old?.name == row.name && old?.color_key == row.color_key) continue
        if (!append(listOf(operation(if (old == null) "container.create" else "container.edit", row.id) {
                put("kind", "collection")
                put("name", row.name)
                put("color_key", row.color_key)
                if (old == null) put("parent_id", row.parent_id)
            }))) return finish()
        children[row.id] = row.copy(sort_order = old?.sort_order ?: children.size)
    }
    for (row in target.items) {
        val old = books[row.id]
        if (row == old) continue
        val changes = row.changes(old)
        if (changes.isEmpty()) continue
        if (!append(changes)) return finish()
        if (old == null) row.tid?.let(newlyLinked::add)
        books[row.id] = if (old == null) row else row.copy(
            query = old.query, created_at_ms = old.created_at_ms,
            native_linked = old.native_linked, serial_status = old.serial_status,
        )
    }
    for (id in books.keys - wantedBooks.keys) {
        if (!append(listOf(operation("item.delete", id)))) return finish()
        books.remove(id)
    }
    for (id in parents.keys - wantedParents.keys) {
        if (!append(listOf(operation("container.delete", id) {
                put("kind", "category")
                put("move_to_default", false)
            }))) return finish()
        parents.remove(id)
        children.keys.removeAll(children.values.filter { it.parent_id == id }.map { it.id }.toSet())
    }
    for (id in children.keys - wantedChildren.keys) {
        if (!append(listOf(operation("container.delete", id) { put("kind", "collection") }))) return finish()
        children.remove(id)
    }
    fun reorder(kind: String, ids: List<String>, wanted: List<String>, update: (String, Int) -> Unit): Boolean {
        val current = ids.toMutableList()
        for ((index, id) in wanted.withIndex()) {
            if (current[index] == id) continue
            if (!append(listOf(operation("container.move", id) {
                    put("kind", kind)
                    put("before_id", current[index])
                }))) return false
            current.remove(id)
            current.add(index, id)
            current.forEachIndexed { order, key -> update(key, order) }
        }
        return true
    }
    if (!reorder("category", parents.keys.toList(), wantedParents.keys.toList()) { id, order ->
            parents[id] = parents.getValue(id).copy(sort_order = order)
        }) return finish()
    val groups = children.values.groupBy { it.parent_id }
    for ((parent, rows) in target.collections.groupBy { it.parent_id }) {
        if (!reorder("collection", groups.getValue(parent).map { it.id }, rows.map { it.id }) { id, order ->
                children[id] = children.getValue(id).copy(sort_order = order)
            }) return finish()
    }
    return finish()
}
