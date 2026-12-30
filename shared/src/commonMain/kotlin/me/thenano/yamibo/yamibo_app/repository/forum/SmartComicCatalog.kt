package me.thenano.yamibo.yamibo_app.repository.forum

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.page.ComicCatalogPage
import io.github.littlesurvival.dto.page.ComicChapter
import io.github.littlesurvival.dto.query.ReaderQuery
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.ForumRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.repository.thread.InFlightReads
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration.Companion.hours

class SmartComicCatalog(factory: DiskCacheFactory) {
    @Serializable
    private data class Snapshot(val checkedAt: Long, val threads: List<ComicChapter>, val verified: Boolean = false)
    private val cache = factory.create<Snapshot>("smart_comic", maxSize = 80)

    private val searches = InFlightReads<String, YamiboResult<List<ComicCatalogPage>>>()

    private val works = factory.database.smartComicWorkQueries
    private val json = factory.json

    data class SavedWork(val id: Long, val fid: ForumId, val title: String, val lastTid: ThreadId?,
                         val completeAt: Long?, val members: List<ComicChapter>)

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
        val rows = works.members(work.id).executeAsList()
        val chapters = rows.mapIndexedNotNull { index, row -> chapterSummary(row, number = index + 1) }
        SavedWork(work.id, fid, work.title, work.lastTid?.let { ThreadId(it.toInt()) },
            work.completeAt?.takeIf { chapters.size == rows.size }, chapters)
    }

    suspend fun downloadedReaderChapters(owner: UserId, fid: ForumId, tid: ThreadId): List<ComicChapter> = withContext(Dispatchers.IO) {
        val chapters = works.downloadedReaderChapters(owner.value.toLong(), fid.value.toLong(), tid.value.toLong())
            .executeAsOneOrNull() ?: return@withContext emptyList()
        listOfNotNull(
            chapterSummary(chapters.summary.takeIf { chapters.ordinal >= 0 }, tid.value.toLong()),
            chapterSummary(chapters.resumeSummary, chapters.resumeTid),
        )
    }

    /** Before 2.0 a saved chapter was a list row. Its ordinal and title are still sufficient offline. */
    private fun chapterSummary(summary: String?, expectedTid: Long? = null, number: Int = 1): ComicChapter? {
        if (summary == null) return null
        return try {
            val row = json.parseToJsonElement(summary) as? JsonObject ?: return null
            val id = (row["tid"] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: return null
            if (expectedTid != null && id.toLong() != expectedTid) return null
            if ("number" in row) return json.decodeFromJsonElement(ComicChapter.serializer(), row)
            val name = (row["title"] as? JsonPrimitive)?.contentOrNull ?: return null
            val work = smartComicTitle(name)
            ComicChapter(ThreadId(id), name, work.chapter, work.part, number)
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    suspend fun saveWork(owner: UserId, fid: ForumId, seed: ComicChapter,
                         members: List<ComicChapter>, complete: Boolean): Long = withContext(Dispatchers.IO) {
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

    private suspend fun compatibleMembership(owner: UserId, fid: ForumId, chapters: List<ComicChapter>,
                                             coverSaved: Boolean = false) = withContext(Dispatchers.IO) {
        val memberships = chapters.chunked(400).flatMap { batch ->
            works.memberOwners(owner.value.toLong(), fid.value.toLong(), batch.map { it.tid.value.toLong() }).executeAsList()
        }
        val workIds = memberships.map { it.workId }.distinct()
        if (workIds.size > 1) return@withContext false
        val id = workIds.singleOrNull() ?: return@withContext true
        !coverSaved || chapters.mapTo(hashSetOf()) { it.tid.value.toLong() }.containsAll(works.activeMemberTids(id).executeAsList())
    }

    fun chapters(seed: ComicChapter, candidates: List<ComicChapter>): List<ComicChapter> {
        val work = smartComicTitle(seed.title)
        return orderChapters(listOf(seed) + candidates.filter { work.matches(smartComicTitle(it.title)) })
    }

    fun workName(seed: ComicChapter) = smartComicTitle(seed.title).query

    suspend fun load(
        fid: ForumId, seed: ComicChapter, local: List<ThreadSummary>, forum: ForumRepository,
        auth: AuthRepository, refresh: Boolean, onCached: (List<ComicChapter>) -> Unit,
        onVerified: () -> Unit = {}, seedAuthorId: UserId? = null, reverse: Boolean = false,
    ): YamiboResult<List<ComicChapter>> {
        if (seed.tid.value <= 0 || fid.value <= 0) return invalidRequest()
        val work = smartComicTitle(seed.title)
        val account = auth.currentUser()?.user?.uid
        val session = auth.cookieStore.load().orEmpty()
        val scope = readerAccessScope(session)
        fun sameReader() = auth.currentUser()?.user?.uid == account && readerAccessScope(auth.cookieStore.load().orEmpty()) == scope
        val author = seedAuthorId ?: local.firstOrNull { it.tid == seed.tid }?.author?.uid
        val key = listOf(scope, account?.value, fid.value, work.nameKey, work.credit ?: author?.value ?: seed.tid.value)
            .joinToString("|").encodeUtf8().sha256().hex()
        val snapshot = account?.let { withContext(Dispatchers.IO) { cache.get(key) } }
        val neighbors = local.matchingChapters(fid, seed, author)
        if (!refresh && account != null && snapshot?.verified == true &&
            currentTimeMillis() - snapshot.checkedAt in 0L until 2.hours.inWholeMilliseconds) {
            val ids = snapshot.threads.mapTo(hashSetOf()) { it.tid }
            if (seed.tid in ids && neighbors.all { it.tid in ids } &&
                compatibleMembership(account, fid, snapshot.threads, coverSaved = true)) {
                if (!sameReader()) return loginRequired()
                onVerified()
                return YamiboResult.Success(snapshot.threads)
            }
        }
        val saved = account?.let { savedWork(it, fid, seed.tid) }
        val initial = orderChapters(listOf(seed) + neighbors + snapshot?.threads.orEmpty() + saved?.members.orEmpty())
        if (!sameReader()) return loginRequired()
        onCached(initial)
        val result = searches.read("${key}_${seed.tid.value}_$reverse") {
            val client = auth.yamiboClient
            client.setNativeCookies(session)
            collectCatalog(fid, seed.tid, reverse) { page ->
                if (!sameReader()) loginRequired()
                else client.forum.viewthread.comiccatalog.get(ReaderQuery(seed.tid, page, reverse))
            }
        }
        if (!sameReader()) return loginRequired()
        var truncated = false
        val chapters = when (result) {
            is YamiboResult.Success -> {
                truncated = result.value.any { it.scanTruncated }
                // The panel controls display direction. Always persist canonical chapter numbers.
                val rows = result.value.flatMap { it.chapters }
                if (reverse) rows.reversed() else rows
            }
            is YamiboResult.ApiFailure -> {
                // Only unsupported boards use the old title search. Never bypass a denied read.
                if (result.code != "comic_thread_unsupported" || work.nameKey.length < 2) return result
                when (val fallback = search(forum, auth, fid, work.query, ::sameReader)) {
                    is YamiboResult.Success -> fallback.value.matchingChapters(fid, seed, author)
                    is YamiboResult.Failure -> return fallback
                    is YamiboResult.ApiFailure -> return fallback
                    is YamiboResult.WafChallenge -> return fallback
                }
            }
            is YamiboResult.Failure -> return result
            is YamiboResult.WafChallenge -> return result
        }
        if (!sameReader()) return loginRequired()
        val returned = chapters.mapTo(hashSetOf()) { it.tid }
        if (truncated || initial.any { it.tid !in returned }) {
            val partial = orderChapters(chapters + initial)
            onCached(partial)
            return YamiboResult.Failure(i18n("目前找到 {} 話，目錄尚未確認完整", partial.size))
        }
        if (account != null && compatibleMembership(account, fid, chapters, coverSaved = true)) {
            if (!sameReader()) return loginRequired()
            withContext(Dispatchers.IO) { cache.set(key, Snapshot(currentTimeMillis(), chapters, verified = true)) }
            if (saved != null) saveWork(account, fid, seed, chapters, complete = true)
            if (!sameReader()) return loginRequired()
            onVerified()
        }
        return YamiboResult.Success(chapters)
    }

    private suspend fun collectCatalog(
        board: ForumId,
        seed: ThreadId,
        reverse: Boolean,
        fetch: suspend (Int) -> YamiboResult<ComicCatalogPage>,
    ): YamiboResult<List<ComicCatalogPage>> {
        val pages = mutableListOf<ComicCatalogPage>()
        val seen = mutableSetOf<ThreadId>()
        fun incomplete() = YamiboResult.Failure(i18n("無法載入閱讀目錄"))
        while (true) {
            val number = pages.size + 1
            val page = when (val result = fetch(number)) {
                is YamiboResult.Success -> result.value
                is YamiboResult.Failure -> return result
                is YamiboResult.ApiFailure -> return result
                is YamiboResult.WafChallenge -> return result
            }
            val nav = page.pagination
            val first = pages.firstOrNull()?.pagination
            if (page.fid != board || page.seedTid != seed || page.orderType != (if (reverse) 1 else 0) || nav.page != number ||
                nav.pageSize <= 0 || nav.totalItems <= 0 || nav.totalPages != (nav.totalItems - 1) / nav.pageSize + 1 ||
                (first != null && (first.pageSize != nav.pageSize || first.totalItems != nav.totalItems)) ||
                page.chapters.size != minOf(nav.pageSize, nav.totalItems - seen.size)
            ) return incomplete()
            for (chapter in page.chapters) {
                val expected = if (reverse) nav.totalItems - seen.size else seen.size + 1
                if (chapter.tid.value <= 0 || chapter.title.isBlank() || chapter.number != expected ||
                    !seen.add(chapter.tid)) return incomplete()
            }
            pages += page
            if (!nav.hasMore) break
        }
        return if (seed in seen) YamiboResult.Success(pages) else incomplete()
    }

    private suspend fun search(
        forum: ForumRepository,
        auth: AuthRepository,
        board: ForumId,
        name: String,
        sameReader: () -> Boolean,
    ): YamiboResult<List<ThreadSummary>> {
        val query = name.take(32).trimEnd()
        val threads = linkedMapOf<ThreadId, ThreadSummary>()
        var result = auth.refreshFormHash().flatMapSuccess { forum.fetchSearch(query, board, it) }
        var expectedPage = 1
        var total = 0
        while (true) {
            if (!sameReader()) return loginRequired()
            val page = when (val response = result) {
                is YamiboResult.Success -> response.value
                is YamiboResult.Failure -> return response
                is YamiboResult.ApiFailure -> return response
                is YamiboResult.WafChallenge -> return response
            }
            val nav = page.pagination
            val before = threads.size
            for (thread in page.threads) threads[thread.tid] = thread
            if (nav.page != expectedPage || (page.forumId != null && page.forumId != board) ||
                (expectedPage > 1 && before == threads.size)) return YamiboResult.Failure(i18n("搜尋分頁未前進"))
            total = maxOf(total, nav.total ?: 0)
            if (!(nav.hasMore ?: (nav.page < (nav.totalPages ?: nav.page)))) {
                if (threads.size < total) return YamiboResult.Failure(i18n("搜尋分頁未前進"))
                return YamiboResult.Success(threads.values.toList())
            }
            result = forum.fetchSearchById(page.searchId, ++expectedPage)
        }
    }
}

fun List<ThreadSummary>.matchingChapters(
    board: ForumId,
    seed: ComicChapter,
    author: UserId?,
): List<ComicChapter> {
    val work = smartComicTitle(seed.title)
    return orderChapters(filter { row ->
        val title = smartComicTitle(row.title)
        row.fid == board && (row.tid == seed.tid || work.matches(title) &&
            (work.credit != null && title.credit != null || author != null && author.value > 0 && author == row.author.uid))
    }.asComicChapters())
}

fun List<ThreadSummary>.asComicChapters(): List<ComicChapter> = mapIndexed { index, row ->
    val parsed = smartComicTitle(row.title)
    ComicChapter(row.tid, row.title, parsed.chapter, parsed.part, index + 1)
}

private fun orderChapters(rows: List<ComicChapter>): List<ComicChapter> =
    rows.distinctBy { it.tid }
        .sortedWith(compareBy({ it.chapterNumber ?: smartComicTitle(it.title).chapter ?: Int.MAX_VALUE }, { it.part }, { it.tid.value }))
        .mapIndexed { index, chapter -> chapter.copy(number = index + 1) }
