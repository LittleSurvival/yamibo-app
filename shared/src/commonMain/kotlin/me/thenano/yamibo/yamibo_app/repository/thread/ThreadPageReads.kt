package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.Logger
import me.thenano.yamibo.yamibo_app.ReaderFloorPageQueries
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.core.cache.ThreadForumInfo
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.util.auth.parseCookieStringToMap
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration.Companion.hours

// Partition both serialized pages and their floor index from the 1.x HTML-derived cache.
private fun accessDigest(value: String) = "sdk2:$value".encodeUtf8().sha256().hex()
private val guestReaderScope = accessDigest("")

fun readerAccessScope(header: String): String {
    if (header.isBlank()) return guestReaderScope
    val credentials = parseCookieStringToMap(header)
        .filterKeys { it == AuthRepository.AUTH_COOKIE_KEY || it == AuthRepository.SALT_KEY_COOKIE_KEY || "fidpw" in it }
    if (credentials.isEmpty()) return guestReaderScope
    return accessDigest(credentials.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value}" })
}

private fun threadPagePrefix(tid: ThreadId): String = "${tid.value}_"

internal fun ReaderFloorPageQueries.cachedThreadPages(tid: ThreadId, author: UserId?, scope: String): List<Int> {
    val prefix = threadPagePrefix(tid)
    val suffix = "_${author?.value ?: "all"}_$scope"
    val keys = try {
        getReaderPageKeys("$prefix[0-9]*$suffix").executeAsList()
    } catch (error: Exception) {
        Logger.w("ThreadPageReads", "Failed to list cached thread pages", error)
        return emptyList()
    }
    return keys.mapNotNull { it.removePrefix(prefix).removeSuffix(suffix).toIntOrNull() }
        .filter { it > 0 }.distinct().sorted()
}

internal class ThreadPageReads(factory: DiskCacheFactory, private val cookies: CookieStore) {
    private val threadForums = factory.threadForums
    private val floors = factory.database.readerFloorPageQueries
    private val cache = factory.create<ThreadPage>("thread_page", maxSize = 50, expiration = 24.hours) { key ->
        // Older cache keys have no access scope or associated PID index.
        val parts = key.split('_', limit = 4)
        if (parts.size == 4) {
            val thread = parts[0].toLongOrNull()
            val page = parts[1].toLongOrNull()
            val author = if (parts[2] == "all") 0L else parts[2].toLongOrNull()
            if (thread != null && page != null && author != null) floors.clearPage(parts[3], thread, author, page)
        }
    }
    private val pending = InFlightReads<String, YamiboResult<ThreadPage>>()

    private fun key(tid: ThreadId, author: UserId?, page: Int, scope: String) =
        "${threadPagePrefix(tid)}${page}_${author?.value ?: "all"}_$scope"

    suspend fun fetch(
        tid: ThreadId, author: UserId?, page: Int, reverse: Boolean, openerOnly: Boolean,
        request: suspend (String) -> YamiboResult<ThreadPage>,
    ): YamiboResult<ThreadPage> = withContext(Dispatchers.Default) {
        val session = cookies.load().orEmpty()
        val scope = readerAccessScope(session)
        val key = key(tid, author, page, scope)
        pending.read("${key}_${reverse}_$openerOnly") {
            val result = request(session).validatedThreadPage(tid, page = page, authorId = author)
            val currentSession = cookies.load().orEmpty()
            if (currentSession != session && readerAccessScope(currentSession) != scope) return@read loginRequired()
            if (result is YamiboResult.Success) {
                val value = result.value
                // A catalog entry may only provide a tid. Reader mode then discovers the OP
                // and its result must never be stored as an unfiltered discussion page.
                if (!reverse) store(tid, value.pagination.authorId, page, scope, value)
                val thread = value.thread
                val authorId = thread.author.uid.takeIf { it.value > 0 && thread.author.anonymous != true }
                threadForums.remember(scope, tid, ThreadForumInfo(thread.fid, authorId, thread.title))
            }
            result
        }
    }

    fun get(tid: ThreadId, author: UserId?, page: Int): ThreadPage? =
        cache.get(key(tid, author, page, readerAccessScope(cookies.load().orEmpty())))
            ?.takeIf { it.isValidThreadPage(tid, page = page, authorId = author) }

    fun cachedPages(tid: ThreadId, author: UserId?) =
        floors.cachedThreadPages(tid, author, readerAccessScope(cookies.load().orEmpty()))

    fun pageOf(tid: ThreadId, author: UserId?, pid: PostId): Int? =
        floors.getPage(readerAccessScope(cookies.load().orEmpty()), tid.value.toLong(),
            author?.value?.toLong() ?: 0L, pid.value.toLong()).executeAsOneOrNull()?.toInt()

    private fun store(tid: ThreadId, author: UserId?, page: Int, scope: String, value: ThreadPage) {
        if (ProtectedReaderPosts.contains(value)) return
        val thread = tid.value.toLong()
        val authorScope = author?.value?.toLong() ?: 0L
        val pageNumber = page.toLong()
        cache.set(key(tid, author, page, scope), value) {
            floors.clearPage(scope, thread, authorScope, pageNumber)
            val posts = value.posts.iterator()
            fun nextPid() = posts.next().pid.value.toLong()
            repeat(value.posts.size / 8) {
                floors.rememberEightFloors(scope, thread, authorScope, pageNumber,
                    nextPid(), nextPid(), nextPid(), nextPid(),
                    nextPid(), nextPid(), nextPid(), nextPid())
            }
            while (posts.hasNext()) floors.rememberFloor(scope, thread, authorScope, nextPid(), pageNumber)
        }
    }

    fun set(tid: ThreadId, author: UserId?, page: Int, value: ThreadPage) {
        if (value.pagination.orderType == 0 && value.pagination.authorId == author &&
            value.isValidThreadPage(tid, page = page, authorId = author)
        ) {
            store(tid, author, page, readerAccessScope(cookies.load().orEmpty()), value)
        }
    }

    fun clear(tid: ThreadId) {
        floors.clearThread(tid.value.toLong())
        cache.removeByPrefix(threadPagePrefix(tid))
    }
}
