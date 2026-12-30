package me.thenano.yamibo.yamibo_app.repository.forum

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ThreadSummary
import io.github.littlesurvival.dto.page.ForumPage
import io.github.littlesurvival.dto.query.ForumQuery
import io.github.littlesurvival.dto.value.ForumId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.core.cache.ThreadForumInfo
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.threadLinkForumId
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import kotlin.time.Duration.Companion.hours

internal class ForumPageCache(factory: DiskCacheFactory) {
    private val pages = factory.create<ForumPage>("forum_page", maxSize = 60, expiration = 2.hours)
    private val threadForums = factory.threadForums

    fun key(query: ForumQuery): String = with(query) {
        listOf(forumId.value, page, filter, order, typeId?.value, sortId?.value, archiveId, sinceSeconds,
            specialType, rewardType, digest, sortAll, time, compact).joinToString("_")
    }

    fun invalidate(fid: ForumId) = pages.removeByPrefix("${fid.value}_")

    fun get(key: String, fid: ForumId, session: String): ForumPage? {
        val scope = readerAccessScope(session)
        val scopedKey = "${key}_$scope"
        val page = pages.get(scopedKey) ?: return null
        if (page.isValidFor(fid)) {
            threadForums.rememberListed(scope, page.threadForums(), restored = true)
            return page
        }
        pages.remove(scopedKey)
        return null
    }

    suspend fun store(key: String, fid: ForumId, session: String, result: YamiboResult<ForumPage>): YamiboResult<ForumPage> {
        if (result !is YamiboResult.Success) return result
        val page = result.value
        if (!page.isValidFor(fid)) return YamiboResult.Failure("版塊資料不完整，請重試")
        val scope = readerAccessScope(session)
        withContext(Dispatchers.IO) {
            pages.set("${key}_$scope", page)
            for ((tid, info) in page.threadForums()) {
                threadForums.remember(scope, tid, info)
            }
        }
        return result
    }

    private fun ForumPage.threadForums() = buildMap {
        for (thread in threads) {
            val board = thread.sourceForumId()
            val target = thread.listing?.viewTid ?: thread.tid
            if (target != thread.tid) put(thread.tid, ThreadForumInfo(forum.fid, isRedirect = true))
            if (board != null) {
                put(target, ThreadForumInfo(board, thread.author.uid.takeIf { it.value > 0 }, thread.title))
            }
        }
    }

    private fun ForumPage.isValidFor(fid: ForumId) =
        permissions.canView && forum.fid == fid && forum.name.isNotBlank() && pagination.page > 0
}

fun ThreadSummary.sourceForumId(): ForumId? =
    listing?.linkedGroup?.fid?.takeIf { it.value > 0 }
        ?: listing?.sourceForum?.fid?.takeIf { it.value > 0 }
        ?: fid.takeIf { it.value > 0 }
        ?: threadLinkForumId(url)
