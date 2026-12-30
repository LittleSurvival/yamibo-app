package me.thenano.yamibo.yamibo_app.repository.shelf

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.repository.FavoriteStoreRepository.Companion.DEFAULT_CATEGORY_NAME
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis
import kotlin.uuid.Uuid

internal const val DEFAULT_SHELF_ID = "00000000000000000000000000000000"

internal fun newShelfId(): String = Uuid.random().toHexString()

internal fun Database.ensureShelfDefault() {
    // SQLDelight derives fresh schemas from DDL only, before the first session is activated.
    if (shelfQueries.session().executeAsOneOrNull() == null) {
        shelfQueries.ensureAccount("")
        shelfQueries.activate("", null, "")
    }
    val categories = localFavoriteCategoryQueries
    if (categories.getBySyncId(DEFAULT_SHELF_ID).executeAsOneOrNull() != null) return
    // Only a legacy shelf without the reserved ID may identify its default by name.
    val legacy = categories.getDefaultByName(DEFAULT_CATEGORY_NAME).executeAsOneOrNull()
    if (legacy == null) {
        val now = currentTimeMillis()
        categories.insertCategory(DEFAULT_CATEGORY_NAME, (categories.getMaxSortOrder().executeAsOneOrNull()?.MAX ?: -1L) + 1, now, now)
    }
    val id = legacy?.id ?: categories.getFirstByName(DEFAULT_CATEGORY_NAME).executeAsOne().id
    shelfQueries.setCategoryId(DEFAULT_SHELF_ID, id)
}

internal fun ownerKey(site: String, uid: Long) = "$site#$uid"

object ShelfAccounts {
    private val revision = MutableStateFlow(0L)
    private val localRevision = MutableStateFlow(0L)
    val changes = revision.asStateFlow()
    val edits = localRevision.asStateFlow()

    fun activate(db: Database, site: String, uid: Long?) {
        val queries = db.shelfQueries
        db.transaction {
            val previous = queries.session().executeAsOneOrNull()
            queries.ensureAccount("")
            val owner = uid?.let { ownerKey(site, it) }.orEmpty()
            queries.ensureAccount(owner)
            queries.activate(site, uid, owner)
            db.ensureShelfDefault()
            if (previous?.site != site || previous.uid != uid || previous.owner != owner) {
                afterCommit { published() }
            }
        }
    }

    internal fun published() {
        revision.update { it + 1 }
    }

    internal fun edited() {
        published()
        localRevision.update { it + 1 }
    }
}
