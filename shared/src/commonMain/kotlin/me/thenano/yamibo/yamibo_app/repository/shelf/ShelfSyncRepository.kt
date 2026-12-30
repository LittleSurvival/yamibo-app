package me.thenano.yamibo.yamibo_app.repository.shelf

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.rest.favorites.FavoriteBatch
import io.github.littlesurvival.rest.favorites.FavoritePage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.i18n.i18n

@Serializable
private data class ShelfState(
    val epoch: String,
    val revision: String,
    val remote: ShelfData,
    val maxCategories: Int,
    val device: String,
    val sequence: Long = 1,
    val draft: ShelfData? = null,
    val projected: ShelfData? = null,
    val flight: ShelfFlight? = null,
    val acknowledged: ShelfData? = null,
    val committedRevision: String? = null,
    val importing: Boolean = false,
    val uploaded: Int = 0,
    val conflicts: List<String> = emptyList(),
    val conflictRevision: String? = null,
    val conflictEpoch: String? = null,
    val conflictLocal: ShelfData? = null,
    val resetRevision: String? = null,
    val nextResetAt: Long = 0,
) {
    fun acknowledge(committed: String): ShelfState {
        val batch = checkNotNull(flight)
        return copy(
            flight = null, sequence = sequence + 1,
            acknowledged = batch.expected, committedRevision = committed,
            uploaded = uploaded + batch.count,
        )
    }

    fun status(dirty: Boolean) = ShelfSyncStatus(
        epoch = epoch,
        websiteCount = remote.items.asSequence().filter { it.native_linked }.mapNotNull { it.tid }.distinct().count(),
        categoryCount = (remote.categories.size - 1).coerceAtLeast(0),
        collectionCount = remote.collections.size,
        unlinkedCount = remote.items.count { it.tid != null && !it.native_linked },
        nextResetAt = nextResetAt,
        serialStatus = buildMap {
            remote.items.forEach { item ->
                val tid = item.tid
                val status = item.serial_status
                if (tid != null && status != null) put(tid, status)
            }
        },
        revision = revision,
        conflicts = conflicts,
        pending = flight?.count ?: if (dirty || draft != null || conflicts.isNotEmpty() || acknowledged != null) 1 else 0,
        uploaded = uploaded,
        maxCategories = maxCategories,
        importing = importing,
    )
}

private class ShelfFailure(val result: YamiboResult<Nothing>) : Exception()

private fun <T> YamiboResult<T>.valueOrThrow(): T = when (this) {
    is YamiboResult.Success -> value
    is YamiboResult.ApiFailure -> throw ShelfFailure(this)
    is YamiboResult.Failure -> throw ShelfFailure(this)
    is YamiboResult.NotLoggedIn -> throw ShelfFailure(this)
    is YamiboResult.Maintenance -> throw ShelfFailure(this)
    is YamiboResult.NoPermission -> throw ShelfFailure(this)
    is YamiboResult.WafChallenge -> throw ShelfFailure(this)
}

private fun ShelfTransaction.load() = state?.let {
    val saved = Json.decodeFromString<ShelfState>(it)
    receipt?.let(saved::acknowledge) ?: saved
}

private fun ShelfTransaction.save(value: ShelfState) {
    state = Json.encodeToString(value)
}

// Serial status and website membership are server facts retained in the per-account checkpoint.
// SQLite stores editable fields. A local placement edit must preserve those server-only facts.
private fun ShelfData.withCardState(source: ShelfData?): ShelfData {
    if (source == null) return this
    val previous = source.items.associateBy { it.id }
    return copy(items = items.map { item ->
        val old = previous[item.id] ?: return@map item
        if (item.tid == null) item else item.copy(
            serial_status = old.serial_status,
            native_linked = old.native_linked,
            cover_manual = item.cover_manual || old.cover_manual && item.cover == old.cover,
        )
    })
}

/** Reads are staged in memory. Cancellation before the last page leaves both SQLite and its cursor intact. */
private data class Download(
    val page: FavoritePage,
    val data: ShelfData,
    val deleted: Set<String>,
    val snapshot: Boolean,
)

class ShelfSyncRepository internal constructor(
    private val client: YamiboClient,
    private val store: ShelfStore,
    private val uid: Long,
) {
    constructor(client: YamiboClient, db: Database, site: String, uid: Long) :
        this(client, DatabaseShelfStore(db, site, uid), uid) {
        require(site == client.appFavorites.site) { i18n("登入站點與書架站點不符") }
    }

    private companion object {
        val syncLock = Mutex()
    }

    private suspend fun result(block: suspend () -> ShelfSyncStatus): YamiboResult<ShelfSyncStatus> = try {
        YamiboResult.Success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: ShelfFailure) {
        e.result
    } catch (e: Exception) {
        YamiboResult.Failure(e.message ?: i18n("無法同步書架"), e)
    }

    suspend fun status() = result {
        store.transaction { load()?.status(dirty) ?: ShelfSyncStatus() }
    }

    private fun checkUid(actual: Long) {
        check(uid > 0 && actual == uid) { i18n("登入帳號已變更，書架同步已停止") }
    }

    private suspend fun session() = client.appFavorites.session().valueOrThrow().also { checkUid(it.uid) }

    suspend fun reset(preview: ShelfSyncStatus) = result {
        syncLock.withLock {
            val hash = session().formhash
            val previous = store.transaction {
                val saved = load()
                check(saved != null && saved.status(dirty).pending == 0 && preview.epoch == saved.epoch &&
                    preview.revision == saved.revision) { i18n("書櫃已變更，請重新確認") }
                saved
            }
            val receipt = client.appFavorites.reset(hash, uid, previous.epoch, previous.revision).valueOrThrow()
            checkUid(receipt.uid)
            check(receipt.epoch == previous.epoch && receipt.committed_rev.toLong() == previous.revision.toLong() + 1) {
                i18n("書櫃已變更，請重新確認")
            }
            // Never repeat this operation on a timeout. The next ordinary pull recovers its snapshot.
            publish(previous, download(previous, true), null)
        }
    }

    suspend fun sync(
        resolution: ShelfResolution? = null,
        onProgress: (ShelfSyncStatus) -> Unit = {},
    ) = result {
        syncLock.withLock { synchronize(resolution, onProgress) }
    }

    suspend fun refreshAll(onProgress: (ShelfSyncStatus) -> Unit) = result {
        syncLock.withLock {
            val ready = synchronize(null, onProgress)
            if (ready.pending != 0 || ready.errors.isNotEmpty()) return@withLock ready
            val epoch = checkNotNull(ready.epoch)
            var revision = checkNotNull(ready.revision)
            var after: Long? = null
            var checked = 0
            var updated = 0
            var skipped = 0
            val hash = session().formhash
            do {
                currentCoroutineContext().ensureActive()
                val page = client.appFavorites.refresh(hash, uid, epoch, revision, after).valueOrThrow()
                checkUid(page.uid)
                val next = page.next_tid
                check(page.epoch == epoch && (next == null || next > (after ?: 0L)) &&
                    page.committed_rev.toLong() == revision.toLong() + if (page.updated > 0) 1L else 0L) {
                    i18n("書架分頁版本不一致，請重試")
                }
                after = next
                revision = page.committed_rev
                checked += page.checked
                updated += page.updated
                skipped += page.skipped
                onProgress(ready.copy(checked = checked, updated = updated, skipped = skipped))
            } while (after != null)
            val done = if (updated > 0) synchronize(null) {} else ready
            done.copy(checked = checked, updated = updated, skipped = skipped)
        }
    }

    private suspend fun synchronize(
        resolution: ShelfResolution?,
        onProgress: (ShelfSyncStatus) -> Unit,
    ): ShelfSyncStatus {
        var hash: String? = null
        var retries = 0
        val unavailable = mutableSetOf<Long>()
        var staged: ShelfState? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            // syncLock serializes checkpoint writers. Recheck the active account on every pass, but
            // don't deserialize the same multi-page draft we just committed in this invocation.
            var saved = store.transaction { staged ?: load() }
            staged = null
            val flight = saved?.flight
            if (saved != null && flight != null) {
                val formhash = hash ?: session().formhash.also { hash = it }
                val response = client.appFavorites.mutate(formhash, flight.raw)
                if (response is YamiboResult.ApiFailure && response.code in setOf("revision_conflict", "snapshot_required")) {
                    saved = saved.copy(flight = null)
                    store.transaction { save(saved) }
                    if (++retries > 3) throw ShelfFailure(response)
                } else if (response is YamiboResult.ApiFailure && response.statusCode == 422) {
                    // The whole transaction rolled back, so the next batch can reuse this sequence.
                    saved = saved.copy(flight = null)
                    store.transaction { save(saved) }
                    val tids = (response.details as? JsonObject)?.get("unavailable_tids") as? JsonArray
                    if (!saved.importing || response.code != "favorite_not_allowed" || tids == null ||
                        !unavailable.addAll(tids.mapNotNull { (it as? JsonPrimitive)?.longOrNull })) {
                        throw ShelfFailure(response)
                    }
                } else {
                    val receipt = response.valueOrThrow()
                    checkUid(receipt.uid)
                    check(receipt.epoch == saved.epoch && receipt.device_id == saved.device &&
                        receipt.seq == saved.sequence.toString() && receipt.committed_rev.toLong() == saved.revision.toLong() + 1) { i18n("書架回執與待送批次不符") }
                    // The validated receipt plus the existing flight fully describe the acknowledged state.
                    store.transaction { recordReceipt(receipt.committed_rev) }
                    saved = saved.acknowledge(receipt.committed_rev)
                    onProgress(saved.status(false))
                    retries = 0
                }
            }
            val status = publish(saved, download(saved), resolution, unavailable) { staged = it }
            onProgress(status)
            if (status.pending == 0 || status.conflicts.isNotEmpty() || status.errors.isNotEmpty()) return status
        }
    }

    private suspend fun download(saved: ShelfState?, forceSnapshot: Boolean = false): Download {
        var snapshot = saved == null || forceSnapshot
        repeat(4) { attempt ->
            try {
                val initial = if (snapshot) ShelfData() else requireNotNull(saved).remote
                val categories by lazy(LazyThreadSafetyMode.NONE) { initial.categories.associateBy { it.id }.toMutableMap() }
                val collections by lazy(LazyThreadSafetyMode.NONE) { initial.collections.associateBy { it.id }.toMutableMap() }
                val items by lazy(LazyThreadSafetyMode.NONE) { initial.items.associateBy { it.id }.toMutableMap() }
                val deleted = mutableSetOf<String>()
                var token: String? = null
                var first: FavoritePage? = null
                do {
                    currentCoroutineContext().ensureActive()
                    val page = if (saved == null || snapshot) client.appFavorites.snapshot(200, token).valueOrThrow()
                    else client.appFavorites.changes(saved.epoch, saved.revision, 200, token).valueOrThrow()
                    checkUid(page.uid)
                    check(page.reset_rev != null) { i18n("站點暫時無法提供書架同步，本機收藏已保留。") }
                    if (first == null) first = page
                    check((snapshot || page.epoch == saved?.epoch) && first.epoch == page.epoch &&
                        first.head_rev == page.head_rev) { i18n("書架分頁版本不一致，請重試") }
                    if (!snapshot && token == null && page.next_page_token == null && saved?.revision == page.head_rev &&
                        page.categories.isEmpty() && page.collections.isEmpty() && page.items.isEmpty()) {
                        return Download(page, initial, emptySet(), false)
                    }
                    for (row in page.categories) {
                        if (row.deleted) { categories.remove(row.id); deleted += row.id } else categories[row.id] = row
                    }
                    for (row in page.collections) {
                        if (row.deleted) { collections.remove(row.id); deleted += row.id } else collections[row.id] = row
                    }
                    for (row in page.items) {
                        if (row.deleted) { items.remove(row.id); deleted += row.id } else items[row.id] = row
                    }
                    token = page.next_page_token
                    if (token == null) {
                        val data = ShelfData(categories.values.toList(), collections.values.toList(), items.values.toList())
                        return Download(page, data, deleted, snapshot)
                    }
                } while (true)
            } catch (error: ShelfFailure) {
                if (attempt == 3) throw error
                when ((error.result as? YamiboResult.ApiFailure)?.code) {
                    "snapshot_required" -> snapshot = true
                    "page_stale" -> Unit
                    else -> throw error
                }
            }
        }
        error(i18n("書架持續變更，請稍後重試"))
    }

    private suspend fun publish(
        saved: ShelfState?,
        received: Download,
        resolution: ShelfResolution?,
        unavailable: Set<Long> = emptySet(),
        onStaged: (ShelfState) -> Unit = {},
    ): ShelfSyncStatus = store.transaction {
        val page = received.page
        val unclaimed = hasLegacy
        if (saved != null && !dirty && !unclaimed && received.data === saved.remote &&
            saved.flight == null && saved.acknowledged == null && saved.draft == null && saved.conflicts.isEmpty() &&
            saved.maxCategories == page.limits.max_categories && saved.resetRevision == page.reset_rev &&
            saved.nextResetAt == page.next_reset_at_ms) {
            return@transaction saved.status(false)
        }
        val remote = received.data.sorted()
        val epochChanged = saved != null && saved.epoch != page.epoch
        if (saved?.committedRevision != null && !epochChanged) {
            val version = page.head_rev.toLong()
            val committed = saved.committedRevision.toLong()
            check(version > committed || version == committed && remote == saved.acknowledged) {
                i18n("讀回的書架與提交結果不符，請重新同步")
            }
        }
        // A matching read-back confirms this prefix of the import. SQLite already contains the full
        // validated union. Any local edit, intervening remote change or limit change requires a rebase.
        val importing = saved?.importing == true && !dirty
        val continuation = saved?.draft?.takeIf {
            importing && !unclaimed && !epochChanged && saved.maxCategories == page.limits.max_categories &&
                saved.committedRevision == page.head_rev
        }
        val local = if (continuation != null) saved.projected ?: continuation
            else read().withCardState(saved?.draft ?: saved?.remote)
        if (local.errors.isNotEmpty()) return@transaction ShelfSyncStatus(errors = local.errors)
        val current = if (continuation != null) continuation else if (saved == null) {
            // Account-scoped edits made before the first successful download already have a known owner.
            if (local.hasLegacyData) remote.importFrom(local) else remote
        } else {
            val previous = saved.remote.sorted()
            val desired = saved.draft ?: previous
            val edits = if (!dirty) desired else if (saved.projected == null) local
                else desired.reconcile(saved.projected, local, ShelfResolution.KeepLocal).data
            val selection = resolution.takeIf {
                saved.conflictRevision == page.head_rev && saved.conflictEpoch == page.epoch && saved.conflictLocal == local
            }
            val merged = remote.reconcile(
                saved.acknowledged ?: previous, edits, selection,
                received.snapshot, epochChanged || (page.reset_rev?.toLong() ?: 0L) > saved.revision.toLong(), received.deleted,
                additionsOnly = importing,
            )
            if (merged.conflicts.isNotEmpty()) {
                val held = saved.copy(
                    conflicts = merged.conflicts,
                    conflictRevision = page.head_rev,
                    conflictEpoch = page.epoch,
                    conflictLocal = local,
                )
                save(held)
                return@transaction held.status(dirty)
            }
            merged.data
        }
        // Flush ordinary edits separately. A migration must never turn an absent local row into a deletion.
        val guest = if (unclaimed && (saved == null || current == remote)) readLegacy() else null
        val target = if (guest != null) {
            val merged = current.importFrom(guest)
            merged.copy(errors = current.errors + guest.errors + merged.errors)
        } else current
        if (continuation == null) {
            val issues = target.validate(page.limits.max_categories, remote)
            if (issues.isNotEmpty()) return@transaction (saved?.status(dirty) ?: ShelfSyncStatus()).copy(errors = issues)
        }
        val device = if (saved == null || epochChanged) newShelfId() else saved.device
        val sequence = if (saved == null || epochChanged) 1L else saved.sequence
        val batch = FavoriteBatch(uid, page.epoch, device, sequence.toString(), page.head_rev, emptyList())
        // Exclude only new, explicitly refused threads from this pass. Keep the complete local draft
        // so a later sync can retry them even if the app exits before the next batch.
        val deferred = if (unavailable.isEmpty()) emptyList() else {
            val existing = remote.items.mapTo(mutableSetOf()) { it.id }
            target.items.filter { it.tid in unavailable && it.id !in existing }
        }
        val upload = if (deferred.isEmpty()) target else target.copy(items = target.items - deferred.toSet())
        val flight = remote.plan(upload, batch, page.limits.max_categories)
        val pending = flight != null || deferred.isNotEmpty()
        if (guest != null) claim()
        val unchangedProjection = continuation != null || saved?.projected == local && (saved.draft ?: saved.remote.sorted()) == target
        val projected = if (guest != null || saved == null || target != local && !unchangedProjection) {
            val cards = when {
                guest != null -> guest
                saved == null || importing -> local
                epochChanged || saved.resetRevision != page.reset_rev -> null
                else -> saved.projected
            }
            replace(if (cards == null) target else target.withLocalCards(cards, saved?.remote))
            read().withCardState(target).also { check(it.errors.isEmpty()) { it.errors.joinToString() } }
        } else local
        val next = ShelfState(
            page.epoch, page.head_rev, received.data, page.limits.max_categories, device, sequence,
            draft = target.takeIf { pending },
            projected = projected.takeIf { it != target },
            flight = flight,
            importing = pending && (guest != null || saved == null || importing),
            uploaded = saved?.uploaded ?: 0,
            resetRevision = page.reset_rev,
            nextResetAt = page.next_reset_at_ms,
        )
        save(next)
        clearDirty()
        if (flight != null) onStaged(next)
        val status = next.status(false)
        if (flight != null || deferred.isEmpty()) status else {
            val names = deferred.distinctBy { it.tid }.mapNotNull { it.name }
            status.copy(errors = listOf(i18n("有 {} 篇帖子暫時無法收藏，已保留在本機。", names.size)) + names.take(10))
        }
    }
}
