package me.thenano.yamibo.yamibo_app.repository.shelf

import io.github.littlesurvival.rest.favorites.FavoriteIds
import io.github.littlesurvival.rest.favorites.FavoriteItem
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.RssSearchSubscription
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis

/** Update surviving rows in place so open screens and local notification filters keep their row IDs. */
internal fun Database.publishShelf(data: ShelfData) {
    check(data.errors.isEmpty())
    val now = currentTimeMillis()
    val categories = localFavoriteCategoryQueries
    val collections = localFavoriteCollectionQueries
    val items = localFavoriteItemQueries
    val oldParents = categories.getAll().executeAsList().associateBy { it.syncId }.toMutableMap()
    val oldChildren = collections.getAll().executeAsList().associateBy { it.syncId }.toMutableMap()
    val parents = data.categories.associate { row ->
        val order = checkNotNull(row.sort_order).toLong()
        val name = checkNotNull(row.name)
        val old = oldParents.remove(row.id)
        val id = if (old == null) {
            categories.insertCategory(name, order, now, now)
            categories.getFirstByName(name).executeAsOne().id.also { categories.setSyncId(row.id, it) }
        } else {
            if (old.name != name) categories.updateCategoryName(name, now, old.id)
            if (old.sortOrder != order) categories.updateCategoryOrder(order, now, old.id)
            old.id
        }
        row.id to id
    }
    check(DEFAULT_SHELF_ID in parents)
    val children = data.collections.associate { row ->
        val parent = parents.getValue(checkNotNull(row.parent_id))
        val order = checkNotNull(row.sort_order).toLong()
        val name = checkNotNull(row.name)
        val color = checkNotNull(row.color_key)
        val old = oldChildren.remove(row.id)
        val id = if (old == null) {
            collections.insertCollection(parent, name, color, order, now, now)
            collections.getLatestByCategoryId(parent).executeAsOne().id.also { collections.setSyncId(row.id, it) }
        } else {
            check(old.categoryId == parent)
            if (old.name != name || old.colorKey != color) collections.updateCollection(name, color, now, old.id)
            if (old.sortOrder != order) collections.updateCollectionOrder(order, now, old.id)
            old.id
        }
        row.id to id
    }

    val oldItems = items.getAll().executeAsList().associateBy { Triple(it.targetType, it.targetId, it.authorId) }.toMutableMap()
    val subscriptions = rssSearchSubscriptionQueries.getAll().executeAsList()
        .groupBy { FavoriteIds.rss(it.query, it.forumId?.takeIf { fid -> fid > 0 }) }
    val rssTargets = oldItems.values.filter { it.targetType == "RssSearch" }.mapTo(mutableSetOf()) { it.targetId }
    val direct = localFavoriteItemCategoryCrossRefQueries
    val nested = localFavoriteItemCollectionCrossRefQueries
    val oldDirect = direct.getAll().executeAsList().groupBy({ it.itemId }, { it.categoryId })
    val oldNested = nested.getAll().executeAsList().groupBy({ it.itemId }, { it.collectionId })
    for (row in data.items) {
        val type = checkNotNull(row.type)
        val thread = type == "ThreadNormal" || type == "ThreadNovel"
        val target = when (type) {
            "ThreadNormal", "ThreadNovel" -> checkNotNull(row.tid)
            "TagManga" -> checkNotNull(row.tag_id)
            "RssSearch" -> subscriptionFor(row, subscriptions[row.id].orEmpty(), rssTargets, now)
            else -> error(type)
        }
        val author = row.author_id ?: 0L
        val old = oldItems.remove(Triple(type, target, author))
        val title = checkNotNull(if (thread) row.name else row.title)
        val cover = if (thread) row.cover else old?.coverUrl
        val fid = if (thread) row.fid else old?.forumId
        val created = checkNotNull(row.created_at_ms)
        val favorite = checkNotNull(row.favorite_at_ms)
        val id = if (old == null) {
            items.insertFavoriteItem(type, target, title, cover, null, fid, null, author, created, favorite)
            items.findByTarget(type, target, author).executeAsOne().id
        } else {
            if (old.createdAt != created) shelfQueries.setCreatedAt(created, old.id)
            if (old.title != title || old.coverUrl != cover || old.forumId != fid || old.lastFavoriteStatusUpdateAt != favorite) {
                items.updateFavoriteItem(
                    title, cover, old.lastUpdatedTime, fid, old.forumName.takeIf { old.forumId == fid },
                    author, favorite, old.id,
                )
            }
            old.id
        }
        if (old?.shelfId != row.id) shelfQueries.setItemId(row.id, id)
        val locations = checkNotNull(row.container_ids)
        val categoryIds = locations.mapNotNull(parents::get).toSet()
        val collectionIds = locations.mapNotNull(children::get).toSet()
        check(locations.isNotEmpty() && categoryIds.size + collectionIds.size == locations.size)
        val beforeDirect = oldDirect[id].orEmpty().toSet()
        val beforeNested = oldNested[id].orEmpty().toSet()
        (beforeDirect - categoryIds).forEach { direct.deleteByItemIdAndCategoryId(id, it) }
        (categoryIds - beforeDirect).forEach { direct.insertCrossRef(id, it, now) }
        (beforeNested - collectionIds).forEach { nested.deleteByItemIdAndCollectionId(id, it) }
        (collectionIds - beforeNested).forEach { nested.insertCrossRef(id, it, now) }
    }
    oldItems.values.forEach { item ->
        val id = item.id
        direct.deleteByItemId(id)
        nested.deleteByItemId(id)
        items.deleteById(id)
    }
    oldChildren.values.forEach { collections.deleteById(it.id) }
    oldParents.values.forEach { categories.deleteById(it.id) }
}

private fun Database.subscriptionFor(
    row: FavoriteItem,
    matches: List<RssSearchSubscription>,
    current: Set<Long>,
    now: Long,
): Long {
    val existing = matches.firstOrNull { it.id in current } ?: matches.firstOrNull()
    if (existing != null) return existing.id
    rssSearchSubscriptionQueries.insertSubscription(
        title = checkNotNull(row.title),
        query = checkNotNull(row.query),
        forumId = row.scope_fid,
        forumName = null,
        enabled = 0,
        createdAt = now,
        updatedAt = now,
        lastRefreshStartedAt = null,
        lastRefreshFinishedAt = null,
        lastRefreshStatus = null,
        lastRefreshMessage = null,
        lastSearchId = null,
        lastTotalCount = 0,
    )
    return rssSearchSubscriptionQueries.lastInsertedId().executeAsOne()
}
