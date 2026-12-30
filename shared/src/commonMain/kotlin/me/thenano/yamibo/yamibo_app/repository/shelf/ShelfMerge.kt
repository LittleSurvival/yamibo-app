package me.thenano.yamibo.yamibo_app.repository.shelf

import io.github.littlesurvival.rest.favorites.FavoriteCategory
import io.github.littlesurvival.rest.favorites.FavoriteCollection
import io.github.littlesurvival.rest.favorites.FavoriteItem
import me.thenano.yamibo.yamibo_app.i18n.i18n

private fun FavoriteItem.addLocations(source: FavoriteItem, base: FavoriteItem? = null): FavoriteItem {
    val current = container_ids.orEmpty()
    val additions = source.container_ids.orEmpty() - base?.container_ids.orEmpty().toSet()
    if (current.containsAll(additions)) return this
    return copy(container_ids = (current + additions).distinct().sorted())
}

/** Only add missing identities and locations. A duplicate keeps the server's card, times and position. */
internal fun ShelfData.importFrom(source: ShelfData): ShelfData {
    val parents = categories.associateBy { it.id }
    val children = collections.associateBy { it.id }
    val books = items.associateBy { it.id }.toMutableMap()
    val errors = mutableListOf<String>()
    for (category in source.categories) {
        if (category.id in children) errors += i18n("集合類型不一致，請調整「{}」", category.name)
    }
    for (collection in source.collections) {
        if (collection.id in parents || children[collection.id]?.let { it.parent_id != collection.parent_id } == true) {
            errors += i18n("小集合的所屬大集合不一致，請調整「{}」", collection.name)
        }
    }
    for (local in source.items) {
        val old = books[local.id]
        books[local.id] = old?.addLocations(local) ?: local
    }
    return ShelfData(
        categories + source.categories.filter { it.id !in parents }
            .mapIndexed { i, row -> row.copy(sort_order = categories.size + i) },
        collections + source.collections.filter { it.id !in children }
            .mapIndexed { i, row -> row.copy(sort_order = collections.size + i) },
        books.values.toList(),
        errors,
    ).sorted()
}

internal data class ShelfMerge(val data: ShelfData, val conflicts: List<String>)

/** Rebase local edits only when their original entities and required locations are unchanged. */
internal fun ShelfData.reconcile(
    base: ShelfData,
    local: ShelfData,
    resolution: ShelfResolution?,
    rebuilt: Boolean = false,
    newEpoch: Boolean = false,
    deleted: Set<String> = emptySet(),
    additionsOnly: Boolean = false,
): ShelfMerge {
    if (local == base) return ShelfMerge(this, emptyList())
    val conflicts = mutableListOf<String>()
    val oldLocations = base.categories.associateBy { it.id } + base.collections.associateBy { it.id }
    val newLocations = categories.associateBy { it.id } + collections.associateBy { it.id }
    val changedLocations = (oldLocations.keys + newLocations.keys).filterTo(mutableSetOf()) {
        oldLocations[it] != newLocations[it]
    }
    val changedContents = mutableSetOf<String>()
    val oldBooks = base.items.associateBy { it.id }
    val newBooks = items.associateBy { it.id }
    for (id in oldBooks.keys + newBooks.keys) {
        if (oldBooks[id] != newBooks[id]) {
            changedContents.addAll(oldBooks[id]?.container_ids.orEmpty())
            changedContents.addAll(newBooks[id]?.container_ids.orEmpty())
        }
    }
    for (row in collections + base.collections) {
        if (row.id in changedLocations || row.id in changedContents) row.parent_id?.let { changedContents += it }
    }

    fun <T : Any> merge(
        original: List<T>, draft: List<T>, incoming: List<T>,
        key: (T) -> String, label: (T) -> String,
        combine: (T?, T, T) -> T? = { _, current, _ -> current },
        changedDependency: (String, T?) -> Boolean,
    ): List<T> {
        val before = original.associateBy(key)
        val edits = draft.associateBy(key)
        val result = incoming.associateBy(key).toMutableMap()
        for (id in before.keys + edits.keys) {
            val old = before[id]
            val wanted = edits[id]
            val current = result[id]
            if (old == wanted || current == wanted) continue
            // A missing formerly visible entity or explicit tombstone always wins over an offline edit.
            if (current == null && (old != null || id in deleted)) continue
            // Another device can add the same book between batches. Apply only uncommitted locations,
            // never the entire old placement list, which could undo a removal on that device.
            if (additionsOnly && !newEpoch && !rebuilt && current != null) {
                if (wanted == null) continue
                val union = combine(old, current, wanted)
                if (union != null) {
                    result[id] = union
                    continue
                }
            }
            if (newEpoch || (rebuilt && old == null) || current != old || changedDependency(id, wanted)) {
                if (resolution == null) conflicts += label(wanted ?: old!!)
                if (resolution != ShelfResolution.KeepLocal) continue
            }
            if (wanted == null) result.remove(id) else result[id] = wanted
        }
        return result.values.toList()
    }
    val parents = merge(base.categories, local.categories, categories, FavoriteCategory::id, { it.name ?: it.id }) { id, row ->
        row == null && id in changedContents
    }
    val children = merge(
        base.collections, local.collections, collections, FavoriteCollection::id, { it.name ?: it.id },
        combine = { _, current, wanted -> current.takeIf { it.parent_id == wanted.parent_id } },
    ) { id, row ->
        (row == null && id in changedContents) || row?.parent_id in changedLocations
    }
    val books = merge(
        base.items, local.items, items, FavoriteItem::id, { it.name ?: it.title ?: it.id },
        combine = { old, current, wanted -> current.addLocations(wanted, old) },
    ) { _, row ->
        row?.container_ids.orEmpty().any { it in changedLocations }
    }
    // A discarded parent can invalidate a local child, then the books placed in it.
    // Resolve only those dependants. Other offline edits still belong in the next batch.
    val useRemote = resolution == ShelfResolution.UseRemote
    val incomingChildren = collections.associateBy { it.id }
    val resolvedParents = if (useRemote) parents.filterNot { it.id in incomingChildren } else parents
    val parentIds = resolvedParents.mapTo(mutableSetOf()) { it.id }
    fun validChild(row: FavoriteCollection) = row.parent_id in parentIds && row.id !in parentIds
    val resolvedChildren = if (useRemote) children.mapNotNull { row ->
        if (validChild(row)) row else incomingChildren[row.id]
    } else children
    val locations = parentIds + resolvedChildren.map { it.id }
    fun validBook(row: FavoriteItem) = locations.containsAll(row.container_ids.orEmpty())
    val resolvedBooks = if (useRemote) books.mapNotNull { row ->
        if (validBook(row)) row else newBooks[row.id]
    } else books
    if (!resolvedChildren.all(::validChild) || !resolvedBooks.all(::validBook)) {
        conflicts += i18n("集合或項目位置已變更，請調整本機位置或使用遠端書架")
    }
    return ShelfMerge(ShelfData(resolvedParents, resolvedChildren, resolvedBooks).sorted(), conflicts.distinct())
}

internal fun ShelfData.validate(limit: Int, remote: ShelfData): List<String> = buildList {
    addAll(errors)
    val previous = remote.categories.associateBy { it.id }
    if (categories.size > limit && categories.any { it.id !in previous }) {
        add(i18n("書架共有 {} 個大集合，站方上限為 {} 個，請先整理", categories.size, limit))
    }
    for (row in categories) {
        val name = row.name.orEmpty()
        if (previous[row.id]?.name == name) continue
        if (name.isBlank() || name.count { !it.isLowSurrogate() } > 25) {
            add(i18n("大集合「{}」名稱須為 1 至 25 字", name))
        }
    }
    val colorPattern = Regex("[A-Za-z0-9_-]{1,32}")
    for (row in collections) {
        val name = row.name.orEmpty()
        if (name.isBlank() || name.encodeToByteArray().size > 256) {
            add(i18n("小集合「{}」名稱不可空白或超過 256 位元組", name))
        }
        if (!colorPattern.matches(row.color_key.orEmpty())) {
            add(i18n("小集合「{}」的顏色代碼無效", name))
        }
    }
    for (row in items) {
        val title = row.name ?: row.title.orEmpty()
        if (title.isBlank() || title.encodeToByteArray().size > 512) {
            add(i18n("收藏 {} 的標題不可空白或超過 512 位元組", row.id))
        }
        if (row.container_ids.orEmpty().size !in 1..64) add(i18n("「{}」須放在 1 至 64 個位置", title))
        if (row.cover.orEmpty().encodeToByteArray().size > 2048) add(i18n("「{}」封面網址超過 2048 位元組", title))
        val query = row.query.orEmpty()
        if (row.type == "RssSearch" && (query.isBlank() || query.encodeToByteArray().size > 512)) {
            add(i18n("「{}」搜尋詞不可空白或超過 512 位元組", title))
        }
    }
}
