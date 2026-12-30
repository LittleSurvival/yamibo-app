package me.thenano.yamibo.yamibo_app.repository.favorite

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.FavoriteType
import io.github.littlesurvival.dto.model.ShelfItem
import io.github.littlesurvival.dto.page.FavoritePage
import io.github.littlesurvival.dto.page.ShelfPage
import io.github.littlesurvival.dto.payload.DeleteFavoritePayload
import io.github.littlesurvival.dto.payload.EditFavoritePayload
import io.github.littlesurvival.dto.payload.FavoritePayload
import io.github.littlesurvival.dto.payload.ShelfBatch
import io.github.littlesurvival.dto.payload.ShelfMutationPayload
import io.github.littlesurvival.dto.payload.ShelfOperation
import io.github.littlesurvival.dto.payload.ShelfRefreshPayload
import io.github.littlesurvival.dto.payload.ShelfResetPayload
import io.github.littlesurvival.dto.query.AddFavoriteQuery
import io.github.littlesurvival.dto.query.DeleteFavoriteQuery
import io.github.littlesurvival.dto.query.DeleteFavoriteTargetQuery
import io.github.littlesurvival.dto.query.EditFavoriteQuery
import io.github.littlesurvival.dto.query.FavoriteQuery
import io.github.littlesurvival.dto.query.ShelfChangesQuery
import io.github.littlesurvival.dto.query.ShelfSnapshotQuery
import io.github.littlesurvival.dto.response.FavoriteResponse
import io.github.littlesurvival.dto.response.ShelfReceipt
import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlin.time.Clock
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.repository.withSdkSession
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore.ShelfDelivery
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies

class FavoriteRepositoryImpl(
    private val cookieStore: CookieStore,
    private val yamiboClient: YamiboClient,
    private val forums: ForumFavoriteStore? = null,
) : FavoriteRepository {
    override suspend fun fetchFavorites(
        userId: UserId?,
        type: FavoriteType,
        page: Int
    ): YamiboResult<FavoritePage> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        if (page < 1) return invalidRequest()
        return yamiboClient.home.space.favorite.get(FavoriteQuery(type, page)).flatMapSuccess { data ->
            when {
                !data.viewer.isLoggedIn || (userId != null && data.viewer.uid != userId) -> loginRequired()
                data.type != type || data.pagination.page != page -> invalidRequest()
                else -> YamiboResult.Success(data)
            }
        }
    }

    override fun articleIds(userId: UserId) = forums?.readArticleIds(userId.value).orEmpty()

    override suspend fun addFavorite(userId: UserId, query: AddFavoriteQuery, payload: FavoritePayload) =
        mutate(userId, query.target, deleting = false) { yamiboClient.home.spacecp.favorite.post(query, payload) }

    override suspend fun editFavorite(id: FavoriteId, payload: EditFavoritePayload): YamiboResult<FavoriteResponse> {
        if (id.value !in 1..16_777_215) return invalidRequest()
        yamiboClient.setNativeCookies(cookieStore.load())
        return yamiboClient.home.spacecp.favorite.post(EditFavoriteQuery(id), payload)
    }

    override suspend fun deleteFavorite(
        userId: UserId,
        target: FavoriteTarget.Writable,
        favoriteId: FavoriteId?,
        formHash: FormHash,
    ) = mutate(userId, target, deleting = true) {
        delete(target, favoriteId, formHash)
    }

    private suspend fun delete(
        target: FavoriteTarget.Writable,
        favoriteId: FavoriteId?,
        formHash: FormHash,
    ): YamiboResult<FavoriteResponse> {
        val favorites = yamiboClient.home.spacecp.favorite
        val payload = DeleteFavoritePayload(formHash)
        return if (favoriteId != null) favorites.post(DeleteFavoriteQuery(favoriteId), payload)
        else favorites.post(DeleteFavoriteTargetQuery(target), payload)
    }

    private suspend fun mutate(
        userId: UserId,
        target: FavoriteTarget.Writable,
        deleting: Boolean,
        submit: suspend () -> YamiboResult<FavoriteResponse>,
    ): YamiboResult<FavoriteResponse> {
        val revision = UserStore.accountRevision
        yamiboClient.setNativeCookies(cookieStore.load())
        val result = submit()
        if (revision != UserStore.accountRevision) return loginRequired()
        if (result is YamiboResult.Success && forums != null) {
            val id = result.value.favoriteId
            when (target) {
                is FavoriteTarget.Forum ->
                    if (deleting) forums.remove(target.id) else forums.upsert(target.id, id)
                is FavoriteTarget.Article -> {
                    val current = articleIds(userId)
                    if (deleting) forums.saveArticleIds(userId.value, current - target.id.value)
                    else if (id != null) forums.saveArticleIds(userId.value, current + (target.id.value to id.value))
                }
                else -> Unit
            }
        }
        return result
    }

    override suspend fun removeFavorite(
        threadId: ThreadId,
        favoriteId: FavoriteId?,
        formHash: FormHash,
    ): YamiboResult<String> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        if (threadId.value <= 0 || formHash.value.isBlank() || (favoriteId != null && favoriteId.value <= 0)) {
            return invalidRequest()
        }
        return delete(FavoriteTarget.Thread(threadId), favoriteId, formHash).mapSuccess { it.message }
    }
}

/** The optional shelf plugin shares thread membership with website favorites. It never overwrites the local library. */
class ShelfRepository(
    private val auth: AuthRepository,
    private val store: ForumFavoriteStore,
) {
    private val api get() = auth.yamiboClient.appFavorites
    private val requests = Mutex()
    private fun account(uid: UserId) = "${api.site}/${uid.value}"
    private fun delivery(uid: UserId) = store.shelfDelivery(account(uid))
    fun hasPending(uid: UserId) = delivery(uid)?.pendingBatch != null
    private fun isCurrent(uid: UserId) = uid.value > 0 && auth.userStore.currentUid() == uid.value

    private suspend fun <T> request(
        uid: UserId,
        block: suspend (FormHash) -> YamiboResult<T>,
    ): YamiboResult<T> = withContext(Dispatchers.Default) {
        requests.withLock {
            if (!isCurrent(uid)) return@withLock loginRequired()
            auth.withSdkSession {
                api.session().flatMapSuccess { session ->
                    if (session.uid != uid || !isCurrent(uid) || session.formHash.value.isBlank()) loginRequired()
                    else block(session.formHash)
                }
            }
        }
    }

    suspend fun load(uid: UserId, previous: ShelfPage? = null): YamiboResult<ShelfPage> = request(uid) {
        val result = pages(uid, previous?.takeIf { it.uid == uid && it.nextPageToken == null })
        if (result is YamiboResult.ApiFailure && result.code in setOf("snapshot_required", "page_stale")) {
            pages(uid, null)
        } else result
    }

    /** Publish one complete revision, even when a category and its contents arrive on different pages. */
    private suspend fun pages(uid: UserId, previous: ShelfPage?): YamiboResult<ShelfPage> {
        val categories = previous?.categories.orEmpty().associateByTo(linkedMapOf()) { it.id }
        val collections = previous?.collections.orEmpty().associateByTo(linkedMapOf()) { it.id }
        val items = previous?.items.orEmpty().associateByTo(linkedMapOf()) { it.id }
        val seen = mutableSetOf<String>()
        var first: ShelfPage? = null
        var token: String? = null
        while (true) {
            if (!isCurrent(uid)) return loginRequired()
            val result = when {
                previous == null -> api.snapshot(if (token == null) ShelfSnapshotQuery(200) else ShelfSnapshotQuery(pageToken = token))
                token == null -> api.changes(ShelfChangesQuery.Since(previous.epoch, previous.headRev, 200))
                else -> api.changes(ShelfChangesQuery.Next(token))
            }
            val page = when (result) {
                is YamiboResult.Success -> result.value
                is YamiboResult.ApiFailure -> return result
                is YamiboResult.Failure -> return result
                is YamiboResult.WafChallenge -> return result
            }
            if (page.uid != uid) return loginRequired()
            val head = page.headRev.toLongOrNull() ?: return invalidRequest()
            if (previous != null && (page.epoch != previous.epoch || head < previous.headRev.toLong() ||
                    (page.resetRev?.toLongOrNull() ?: 0L) > previous.headRev.toLong())
            ) return pages(uid, null)
            if (first == null) first = page
            if (head < 0 || page.epoch.isBlank() || page.epoch != first.epoch || page.headRev != first.headRev ||
                page.resetRev != first.resetRev || page.limits != first.limits
            ) return invalidRequest()
            for (row in page.categories) if (row.deleted) categories.remove(row.id) else categories[row.id] = row
            for (row in page.collections) if (row.deleted) collections.remove(row.id) else collections[row.id] = row
            for (row in page.items) if (row is ShelfItem.Deleted) items.remove(row.id) else items[row.id] = row
            token = page.nextPageToken
            if (token == null) {
                return YamiboResult.Success(page.copy(
                    categories = categories.values.sortedBy { it.sortOrder },
                    collections = collections.values.sortedBy { it.sortOrder },
                    items = items.values.toList(),
                ))
            }
            if (token.isBlank() || !seen.add(token)) return invalidRequest()
        }
    }

    /** Store the exact SDK JSON before network I/O. A retry may replace only the form hash. */
    suspend fun submit(page: ShelfPage, operations: List<ShelfOperation>): YamiboResult<ShelfReceipt> = request(page.uid) { hash ->
        val old = delivery(page.uid)
        if (old?.pendingBatch != null) return@request pendingError()
        val device = old?.receipt?.deviceId ?: newId()
        val seq = ((old?.receipt?.seq?.toLong() ?: 0L) + 1).toString()
        val batch = api.encode(ShelfBatch(page.uid, page.epoch, device, seq, page.headRev, operations))
        if (batch.encodeToByteArray().size > 131072) return@request YamiboResult.Failure(i18n("變更太多，請分批加入。"))
        val expected = ShelfReceipt(page.uid, page.epoch, device, seq, (page.headRev.toLong() + 1).toString())
        val queued = ShelfDelivery(expected, batch)
        if (!store.saveShelfDelivery(account(page.uid), queued)) return@request storageError()
        send(hash, queued, old)
    }

    suspend fun retry(uid: UserId): YamiboResult<ShelfReceipt> = request(uid) { hash ->
        val queued = delivery(uid) ?: return@request invalidRequest()
        if (queued.receipt.uid != uid) return@request invalidRequest()
        send(hash, queued, null)
    }

    private suspend fun send(
        hash: FormHash,
        queued: ShelfDelivery,
        previous: ShelfDelivery?,
    ): YamiboResult<ShelfReceipt> {
        val uid = queued.receipt.uid
        if (!isCurrent(uid)) return loginRequired()
        val batch = queued.pendingBatch ?: return invalidRequest()
        val result = api.mutate(ShelfMutationPayload(hash, batch))
        when {
            result is YamiboResult.Success -> {
                if (result.value != queued.receipt) return pendingError()
                if (!store.saveShelfDelivery(account(uid), ShelfDelivery(result.value))) return storageError()
            }
            result is YamiboResult.ApiFailure && result.statusCode in setOf(400, 409, 422) -> {
                // A conflict rejected this write. A rebooted client may not have the last receipt anymore.
                val reset = result.code in setOf("sequence_gap", "sequence_old", "seq_reused")
                if (!store.saveShelfDelivery(account(uid), if (reset) null else previous)) return storageError()
            }
            else -> return pendingError()
        }
        return result
    }

    /** Discarding an uncertain delivery also retires its device ID to avoid reusing its sequence number. */
    suspend fun discard(uid: UserId): YamiboResult<Unit> = withContext(Dispatchers.Default) {
        requests.withLock {
            if (!isCurrent(uid)) return@withLock loginRequired()
            if (hasPending(uid) && store.saveShelfDelivery(account(uid), null)) YamiboResult.Success(Unit)
            else storageError()
        }
    }

    suspend fun refreshCards(page: ShelfPage): YamiboResult<Int> = request(page.uid) { hash ->
        if (hasPending(page.uid)) return@request pendingError()
        var rev = page.headRev
        var after: ThreadId? = null
        var updated = 0
        do {
            if (!isCurrent(page.uid)) return@request loginRequired()
            val payload = ShelfRefreshPayload(hash, page.uid, page.epoch, rev, after)
            val result = api.refresh(payload)
            if (result !is YamiboResult.Success) return@request result.mapSuccess { updated }
            val answer = result.value
            val next = answer.nextTid
            if (answer.uid != page.uid || answer.epoch != page.epoch ||
                (answer.committedRev.toLongOrNull() ?: -1) < rev.toLong() ||
                next != null && next.value <= (after?.value ?: 0)
            ) return@request invalidRequest()
            updated += answer.updated
            rev = answer.committedRev
            after = next
        } while (after != null)
        YamiboResult.Success(updated)
    }

    suspend fun reset(page: ShelfPage): YamiboResult<Long> = request(page.uid) { hash ->
        if (hasPending(page.uid)) return@request pendingError()
        if ((page.nextResetAtMs ?: 0) > Clock.System.now().toEpochMilliseconds()) {
            return@request YamiboResult.Failure(i18n("尚未到可重建書架的時間。"))
        }
        api.reset(ShelfResetPayload(hash, page.uid, page.epoch, page.headRev)).flatMapSuccess {
            if (it.uid == page.uid && it.epoch == page.epoch &&
                (it.committedRev.toLongOrNull() ?: -1) > page.headRev.toLong()
            ) YamiboResult.Success(it.importedCount) else invalidRequest()
        }
    }

    private fun pendingError() = YamiboResult.Failure(i18n("上次的變更尚未確認，請重試原操作或重新載入後捨棄。"))
    private fun storageError() = YamiboResult.Failure(i18n("無法儲存書架操作紀錄，請檢查可用空間。"))

    companion object {
        const val DEFAULT_ID = "00000000000000000000000000000000"
        fun newId() = Uuid.random().toString().replace("-", "")
    }
}
