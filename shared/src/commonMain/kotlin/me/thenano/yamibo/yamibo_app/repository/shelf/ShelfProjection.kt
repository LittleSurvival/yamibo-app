package me.thenano.yamibo.yamibo_app.repository.shelf

import io.github.littlesurvival.rest.favorites.FavoriteCategory
import io.github.littlesurvival.rest.favorites.FavoriteCollection
import io.github.littlesurvival.rest.favorites.FavoriteIds
import io.github.littlesurvival.rest.favorites.FavoriteItem
import me.thenano.yamibo.yamibo_app.ContentCover
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.LocalFavoriteItem
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.contentcover.normalizeCoverUrl

private val containerId = Regex("[0-9a-f]{32}")

private fun stableId(current: String?, update: (String) -> Unit): String =
    current?.takeIf(containerId::matches) ?: newShelfId().also(update)

private fun LocalFavoriteItem.remoteCover(cover: ContentCover?): String? {
    if (shelfId != null && (coverUrl == null || coverUrl.startsWith("https://") || coverUrl.startsWith("http://"))) return coverUrl
    val automatic = cover?.automaticCoverUrl
    val manual = cover?.manualCoverUrl
    val candidates = if (cover?.dynamicEnabled == 0L) listOf(manual, coverUrl, automatic) else listOf(coverUrl, automatic, manual)
    return candidates.filterNotNull().firstNotNullOfOrNull { candidate ->
        normalizeCoverUrl(candidate)?.takeIf {
            it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
        }
    }
}

/** Preserve a device's cover and forum when the website never supplied them. Keep these display
 * values out of the upload draft and respect later explicit removals from the remote shelf. */
internal fun ShelfData.withLocalCards(source: ShelfData, previous: ShelfData?): ShelfData {
    val local = source.items.associateBy { it.id }
    val before = previous?.items?.associateBy { it.id }
    return copy(items = items.map { row ->
        val card = local[row.id] ?: return@map row
        if (row.tid == null) return@map row
        val old = before?.get(row.id)
        val fid = row.fid ?: card.fid.takeIf { old?.fid == null }
        val cover = row.cover ?: card.cover.takeIf { old?.cover == null }
        if (fid == row.fid && cover == row.cover) row else row.copy(fid = fid, cover = cover)
    })
}

internal fun Database.readShelf(): ShelfData {
    ensureShelfDefault()
    val errors = mutableListOf<String>()
    val parents = mutableMapOf<Long, String>()
    val children = mutableMapOf<Long, String>()
    val categories = localFavoriteCategoryQueries.getAll().executeAsList().map { row ->
        val id = stableId(row.syncId) { shelfQueries.setCategoryId(it, row.id) }
        parents[row.id] = id
        FavoriteCategory(id, name = row.name, sort_order = row.sortOrder.toInt())
    }
    val collections = localFavoriteCollectionQueries.getAll().executeAsList().map { row ->
        val id = stableId(row.syncId) { shelfQueries.setCollectionId(it, row.id) }
        val parent = parents[row.categoryId]
        if (parent == null) errors += i18n("小集合「{}」缺少所屬類別", row.name)
        if (id in parents.values) errors += i18n("小集合「{}」與類別識別碼相同", row.name)
        children[row.id] = id
        FavoriteCollection(id, parent_id = parent, name = row.name, color_key = row.colorKey, sort_order = row.sortOrder.toInt())
    }

    val locations = mutableMapOf<Long, MutableList<String>>()
    localFavoriteItemCategoryCrossRefQueries.getAll().executeAsList().forEach { row ->
        val id = parents[row.categoryId]
        if (id != null) locations.getOrPut(row.itemId) { mutableListOf() } += id
        else errors += i18n("收藏項目 {} 缺少所屬類別", row.itemId)
    }
    localFavoriteItemCollectionCrossRefQueries.getAll().executeAsList().forEach { row ->
        val id = children[row.collectionId]
        if (id != null) locations.getOrPut(row.itemId) { mutableListOf() } += id
        else errors += i18n("收藏項目 {} 缺少所屬小集合", row.itemId)
    }

    val covers = shelfQueries.covers().executeAsList().associateBy { it.targetType to it.targetId }
    val subscriptions = rssSearchSubscriptionQueries.getAll().executeAsList().associateBy { it.id }
    val books = mutableMapOf<String, FavoriteItem>()
    for (row in localFavoriteItemQueries.getAll().executeAsList()) {
        val target = row.targetId
        val item = when (row.targetType) {
            "ThreadNormal", "ThreadNovel" -> {
                val novel = row.targetType == "ThreadNovel"
                val cover = covers[row.targetType to target]
                val portable = row.remoteCover(cover)
                FavoriteItem(
                    id = if (novel) "novel/$target/${row.authorId}" else "thread/$target",
                    tid = target,
                    author_id = row.authorId.takeIf { novel && it > 0 },
                    fid = row.forumId?.takeIf { it > 0 },
                    name = row.title,
                    cover = portable,
                    cover_manual = portable != null && cover?.dynamicEnabled == 0L && cover.manualCoverUrl == portable,
                )
            }
            "TagManga" -> FavoriteItem("tag/$target", tag_id = target, title = row.title)
            "RssSearch" -> {
                val rss = subscriptions[target]
                if (rss == null) {
                    errors += i18n("「{}」缺少 RSS 訂閱來源", row.title)
                    continue
                }
                val scope = rss.forumId?.takeIf { it > 0 }
                FavoriteItem(FavoriteIds.rss(rss.query, scope), query = rss.query, scope_fid = scope, title = row.title)
            }
            else -> {
                errors += i18n("「{}」的收藏類型無法同步", row.title)
                continue
            }
        }
        val previous = books[item.id]
        val ids = (previous?.container_ids.orEmpty() + locations[row.id].orEmpty()).distinct()
        if (ids.isEmpty()) errors += i18n("「{}」沒有收藏位置", row.title)
        books[item.id] = (previous ?: item).copy(
            type = row.targetType,
            created_at_ms = minOf(row.createdAt, previous?.created_at_ms ?: row.createdAt),
            favorite_at_ms = previous?.favorite_at_ms ?: row.lastFavoriteStatusUpdateAt,
            container_ids = ids,
        )
    }
    return ShelfData(categories, collections, books.values.toList(), errors).sorted()
}
