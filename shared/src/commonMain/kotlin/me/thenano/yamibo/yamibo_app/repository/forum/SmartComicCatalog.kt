package me.thenano.yamibo.yamibo_app.repository.forum

import io.github.littlesurvival.YamiboForum
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.SearchId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.model.ThreadSummary
import me.thenano.yamibo.yamibo_app.model.page.SearchPage
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.ForumRepository
import me.thenano.yamibo.yamibo_app.repository.rest.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.rest.loginRequired
import me.thenano.yamibo.yamibo_app.repository.thread.InFlightReads
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration.Companion.hours

class SmartComicCatalog(factory: DiskCacheFactory) {
    @Serializable
    private data class Snapshot(val checkedAt: Long, val threads: List<ThreadSummary>, val verified: Boolean = false)
    private val cache = factory.create<Snapshot>("smart_comic", maxSize = 80)

    private val searches = InFlightReads<String, YamiboResult<ComicSearchPages>>()

    private val works = factory.database.smartComicWorkQueries
    private val json = factory.json

    data class SavedWork(val id: Long, val fid: ForumId, val title: String, val lastTid: ThreadId?,
                         val completeAt: Long?, val members: List<ThreadSummary>)

    private fun replaceResetVisit(id: Long, account: Long, board: Long, chapter: Long, clearedLastVisit: Boolean) {
        val previous = works.latestVisitedMember(id).executeAsOneOrNull()
        works.replaceResetVisit(previous?.tid, previous?.observedAt, account, board, chapter,
            if (clearedLastVisit) 1L else 0L, id)
    }

    suspend fun savedWork(owner: UserId, fid: ForumId, tid: ThreadId): SavedWork? = withContext(Dispatchers.IO) {
        val account = owner.value.toLong()
        val id = works.memberWork(account, fid.value.toLong(), tid.value.toLong()).executeAsOneOrNull()
            ?: return@withContext null
        val work = works.workById(id, account).executeAsOneOrNull() ?: return@withContext null
        SavedWork(work.id, fid, work.title, work.lastTid?.let { ThreadId(it.toInt()) }, work.completeAt,
            works.members(work.id).executeAsList().map { json.decodeFromString<ThreadSummary>(it) })
    }

    suspend fun downloadedReaderChapters(owner: UserId, fid: ForumId, tid: ThreadId): List<ThreadSummary> = withContext(Dispatchers.IO) {
        val chapters = works.downloadedReaderChapters(owner.value.toLong(), fid.value.toLong(), tid.value.toLong())
            .executeAsOneOrNull() ?: return@withContext emptyList()
        listOfNotNull(
            chapterSummary(chapters.summary.takeIf { chapters.ordinal >= 0 }, tid.value.toLong()),
            chapterSummary(chapters.resumeSummary, chapters.resumeTid),
        )
    }

    private fun chapterSummary(summary: String?, expectedTid: Long?): ThreadSummary? = if (summary == null) null else try {
        json.decodeFromString<ThreadSummary>(summary).takeIf { it.tid.value.toLong() == expectedTid }
    } catch (_: SerializationException) {
        null
    }

    suspend fun saveWork(owner: UserId, fid: ForumId, seed: ThreadSummary,
                         members: List<ThreadSummary>, complete: Boolean): Long = withContext(Dispatchers.IO) {
        val account = owner.value.toLong()
        val board = fid.value.toLong()
        val ordered = members.distinctBy { it.tid }
        val name = workName(seed)
        works.transactionWithResult {
            val knownMembers = (ordered + seed).asSequence().map { it.tid.value.toLong() }.distinct().chunked(400).flatMap {
                works.memberOwners(account, board, it).executeAsList()
            }.associate { it.tid to it.workId }
            val seedWork = knownMembers[seed.tid.value.toLong()]
            val known = knownMembers.values.distinct()
            val id = seedWork ?: known.singleOrNull() ?: run {
                works.createWork(account, board, name)
                works.newId().executeAsOne()
            }
            val conflict = known.any { it != id }
            val candidateIds = ordered.mapTo(hashSetOf()) { it.tid.value.toLong() }
            val verified = complete && !conflict && candidateIds.containsAll(works.activeMemberTids(id).executeAsList())
            val accepted = if (conflict) listOf(seed) else ordered
            val previous = works.workById(id, account).executeAsOne()
            // Keep the last verified membership intact when an incomplete search discovers new candidates.
            // Their downloads remain addressable by thread and can join the saved work after verification.
            if (previous.completeAt != null && !verified) return@transactionWithResult id
            if (verified) works.retireMembers(id)
            works.updateTitle(name, currentTimeMillis().takeIf { verified }, id, account)
            val tail = (works.lastOrdinal(id).executeAsOneOrNull() ?: -1L) + 1
            accepted.forEachIndexed { index, chapter ->
                val existingOwner = knownMembers[chapter.tid.value.toLong()]
                if (existingOwner == null || verified && existingOwner == id) {
                    val ordinal = if (verified) index.toLong() else tail + index
                    works.saveMember(account, board, chapter.tid.value.toLong(), id, json.encodeToString(chapter), ordinal)
                }
            }
            id
        }
    }

    suspend fun progress(owner: UserId, fid: ForumId, tids: List<ThreadId>) = withContext(Dispatchers.IO) {
        tids.chunked(400).flatMap { ids ->
            works.progress(owner.value.toLong(), fid.value.toLong(), ids.map { it.value.toLong() }).executeAsList()
        }.associateBy { it.tid }
    }

    suspend fun chapterProgress(owner: UserId, fid: ForumId, tid: ThreadId) = withContext(Dispatchers.IO) {
        works.progress(owner.value.toLong(), fid.value.toLong(), listOf(tid.value.toLong())).executeAsOneOrNull()
    }

    /** Older markUnread changed observedAt, but kept the account's matching last-read work pointer. */
    suspend fun legacyImageVisit(owner: UserId, fid: ForumId, tid: ThreadId) = withContext(Dispatchers.IO) {
        works.legacyImageVisit(owner.value.toLong(), fid.value.toLong(), tid.value.toLong()).executeAsOneOrNull()
    }

    suspend fun hasOtherChapterOwners(owner: UserId, fid: ForumId, tid: ThreadId) = withContext(Dispatchers.IO) {
        works.otherChapterOwners(tid.value.toLong(), owner.value.toLong(), fid.value.toLong()).executeAsOne() > 0
    }

    /** Run on the persistence dispatcher; deleting the last image can fire forgetSmartComicVisit. */
    fun setRead(owner: UserId, fid: ForumId, tid: ThreadId, read: Boolean, at: Long, deleteImage: (() -> Unit)? = null) {
        val account = owner.value.toLong()
        val board = fid.value.toLong()
        val chapter = tid.value.toLong()
        works.transaction {
            val old = works.progress(account, board, listOf(chapter)).executeAsOneOrNull()
            if (old != null && old.observedAt > at) return@transaction
            val lastWork = if (read) null else works.memberWork(account, board, chapter).executeAsOneOrNull()?.takeIf { id ->
                works.workById(id, account).executeAsOneOrNull()?.lastTid == chapter
            }
            deleteImage?.invoke()
            works.saveProgress(account, board, chapter, if (read) old?.page ?: 1L else 1L,
                if (read) old?.imageIndex ?: 0L else 0L, if (read) old?.imageCount ?: 0L else 0L,
                if (read) 1L else 0L, if (read && old != null && old.imageCount > 0L) old.observedAt else at)
            if (lastWork != null) replaceResetVisit(lastWork, account, board, chapter, deleteImage != null)
        }
    }

    suspend fun recordVisit(owner: UserId, fid: ForumId, tid: ThreadId, at: Long,
                            page: Int, pageCount: Int, image: Int, total: Int) = withContext(Dispatchers.IO) {
        val account = owner.value.toLong()
        val board = fid.value.toLong()
        val chapter = tid.value.toLong()
        works.transaction {
            val old = works.progress(account, board, listOf(chapter)).executeAsOneOrNull()
            if (old != null && old.observedAt > at) return@transaction
            val finished = old?.finished == 1L || page == pageCount && image == total - 1
            works.saveProgress(account, board, chapter, page.toLong(), image.toLong(), total.toLong(), if (finished) 1 else 0, at)
            works.memberWork(account, board, chapter).executeAsOneOrNull()?.let { id ->
                works.visit(chapter, at, id, account)
            }
        }
    }

    private suspend fun compatibleMembership(owner: UserId, fid: ForumId, chapters: List<ThreadSummary>,
                                             coverSaved: Boolean = false) = withContext(Dispatchers.IO) {
        val memberships = chapters.chunked(400).flatMap { batch ->
            works.memberOwners(owner.value.toLong(), fid.value.toLong(), batch.map { it.tid.value.toLong() }).executeAsList()
        }
        val workIds = memberships.map { it.workId }.distinct()
        if (workIds.size > 1) return@withContext false
        val id = workIds.singleOrNull() ?: return@withContext true
        !coverSaved || chapters.mapTo(hashSetOf()) { it.tid.value.toLong() }.containsAll(works.activeMemberTids(id).executeAsList())
    }

    fun chapters(seed: ThreadSummary, candidates: List<ThreadSummary>): List<ThreadSummary> {
        return orderedComicChapters(seed, seed.fid, candidates)
    }

    fun workName(seed: ThreadSummary) = smartComicTitle(seed.title).query

    suspend fun load(
        fid: ForumId, seed: ThreadSummary, local: List<ThreadSummary>, forum: ForumRepository,
        auth: AuthRepository, refresh: Boolean, onCached: (List<ThreadSummary>) -> Unit,
        onVerified: () -> Unit = {},
    ): YamiboResult<List<ThreadSummary>> {
        val work = smartComicTitle(seed.title)
        suspend fun ordered(threads: List<ThreadSummary>, saved: List<ThreadSummary> = emptyList()) =
            withContext(Dispatchers.Default) { orderedComicChapters(seed, fid, threads, saved) }
        if (work.nameKey.length < 2) return YamiboResult.Success(ordered(local))
        val account = auth.currentUser()?.uid
        val session = auth.cookieStore.load().orEmpty()
        val scope = readerAccessScope(session)
        fun sameReader() = auth.currentUser()?.uid == account && readerAccessScope(auth.cookieStore.load().orEmpty()) == scope
        val key = listOf(account?.value, fid.value, work.nameKey, work.credit ?: seed.author?.uid?.value ?: seed.tid.value)
            .joinToString("|").encodeUtf8().sha256().hex()
        val snapshot = account?.let { withContext(Dispatchers.IO) { cache.get(key) } }
        if (!refresh && snapshot?.verified == true &&
            currentTimeMillis() - snapshot.checkedAt in 0L until 2.hours.inWholeMilliseconds) {
            val cached = ordered(local, snapshot.threads)
            val ids = snapshot.threads.mapTo(hashSetOf()) { it.tid }
            // A warm hit needs only the saved member IDs, never another decode of the complete directory.
            if (cached.all { it.tid in ids } && compatibleMembership(account, fid, cached, coverSaved = true)) {
                if (!sameReader()) return loginRequired()
                onVerified()
                val updated = cached.associateBy { it.tid }
                return YamiboResult.Success(snapshot.threads.map { updated[it.tid] ?: it })
            }
        }
        val saved = account?.let { savedWork(it, fid, seed.tid) }
        val known = snapshot?.threads.orEmpty() + saved?.members.orEmpty()
        val initial = ordered(local, known)
        if (!sameReader()) return loginRequired()
        onCached(initial)
        return searches.read("${key}_${seed.tid.value}_$scope") {
            if (seed.tid.value <= 0 || fid.value <= 0) return@read invalidRequest()
            val client = auth.yamiboClient
            client.setNativeCookies(session)
            val catalog = collectComicCatalog(fid, seed.tid, known + local + seed) { page ->
                if (!sameReader()) loginRequired() else client.forum.viewthread.comiccatalog.get(seed.tid, page)
            }
            // A denial or a partial catalog must never be turned into a second discovery request.
            if (catalog is YamiboResult.ApiFailure && catalog.code == "comic_thread_unsupported" && sameReader()) {
                search(forum, auth, fid, work.query)
            } else catalog
        }.flatMapSuccess { pages ->
            if (!sameReader()) return@flatMapSuccess loginRequired()
            val returned = pages.threads.mapTo(hashSetOf()) { it.tid }
            val sorted = when {
                !pages.fromCatalog -> ordered(pages.threads + local, known)
                initial.all { it.tid in returned } -> pages.threads
                else -> ordered(local, pages.threads + known)
            }
            if (!sameReader()) return@flatMapSuccess loginRequired()
            val covered = pages.error == null && sorted.all { it.tid in returned }
            if (!covered) {
                onCached(sorted)
                return@flatMapSuccess YamiboResult.Failure(pages.error ?: i18n("目前找到 {} 話，目錄尚未確認完整", sorted.size))
            }
            if (account != null && compatibleMembership(account, fid, sorted)) {
                withContext(Dispatchers.IO) { cache.set(key, Snapshot(currentTimeMillis(), sorted, verified = true)) }
                if (saved != null) saveWork(account, fid, seed, sorted, complete = true)
                if (!sameReader()) return@flatMapSuccess loginRequired()
                onVerified()
            }
            YamiboResult.Success(sorted)
        }
    }

    private suspend fun search(forum: ForumRepository, auth: AuthRepository, fid: ForumId, name: String):
        YamiboResult<ComicSearchPages> {
        val query = name.take(32).trimEnd()
        return auth.refreshFormHash().flatMapSuccess { forum.fetchSearch(query, fid, it) }.flatMapSuccess { first ->
            YamiboResult.Success(collectComicSearch(first, fid) { id, index -> forum.fetchSearchById(query, id, index) })
        }
    }
}

private fun ThreadSummary.belongsTo(board: ForumId?): Boolean {
    val declared = fid ?: tag?.let(YamiboForum::toForumId)
    return declared == null || board == null || declared == board
}

internal fun orderedComicChapters(seed: ThreadSummary, board: ForumId?, candidates: List<ThreadSummary>,
                                  saved: List<ThreadSummary> = emptyList()): List<ThreadSummary> {
    val work = smartComicTitle(seed.title)
    val known = saved.mapTo(hashSetOf()) { it.tid }
    return buildList {
        addAll(listOf(seed))
        addAll(candidates)
        addAll(saved)
    }.asSequence().filter { it.belongsTo(board) }.distinctBy { it.tid }
        .map { it to smartComicTitle(it.title) }
        .filter { (thread, title) -> thread.tid == seed.tid || thread.tid in known || work.matches(title) &&
            (work.credit != null && title.credit != null || seed.author != null && seed.author.uid == thread.author?.uid) }
        .sortedWith(compareBy({ it.second.chapter ?: Int.MAX_VALUE }, { it.second.part }, { it.first.tid.value }))
        .map { it.first }.toList()
}

internal data class ComicSearchPages(
    val threads: List<ThreadSummary>,
    val error: String? = null,
    val fromCatalog: Boolean = false,
)

internal suspend fun collectComicSearch(first: SearchPage, board: ForumId,
    fetch: suspend (SearchId, Int) -> YamiboResult<SearchPage>): ComicSearchPages {
    val threads = mutableListOf<ThreadSummary>()
    val seen = mutableSetOf<ThreadId>()
    var page = first
    var index = 1
    var promisedPages = 1
    var promisedCount = 0
    fun incomplete() = ComicSearchPages(threads, i18n("搜尋分頁未前進"))
    while (true) {
        val nav = page.pageNav
        if (nav?.currentPage?.let { it != index } == true ||
            page.forumId?.let { it != board } == true ||
            page.searchId?.let { first.searchId != null && it != first.searchId } == true) return incomplete()
        val fresh = page.threads.filter { seen.add(it.tid) }
        threads += fresh.filter { it.belongsTo(board) }
        if (index > 1 && fresh.isEmpty()) return incomplete()
        promisedCount = maxOf(promisedCount, page.totalCount)
        promisedPages = maxOf(promisedPages, nav?.totalPages ?: 1)
        if (nav?.nextPageIndex == null && nav?.nextUrl.isNullOrBlank() && index >= promisedPages) {
            return if (seen.size < promisedCount) incomplete() else ComicSearchPages(threads)
        }
        if (nav?.nextPageIndex?.let { it != index + 1 } == true) return incomplete()
        val id = first.searchId ?: return ComicSearchPages(threads, i18n("缺少搜尋分頁識別碼"))
        when (val next = fetch(id, ++index)) {
            is YamiboResult.Success -> page = next.value
            else -> return ComicSearchPages(threads, next.message())
        }
    }
}
