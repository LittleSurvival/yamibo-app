package me.thenano.yamibo.yamibo_app.repository.forum

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.ForumId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.core.cache.ThreadForumInfo
import me.thenano.yamibo.yamibo_app.model.ThreadSummary
import me.thenano.yamibo.yamibo_app.model.page.FilterType
import me.thenano.yamibo.yamibo_app.model.page.ForumPage
import me.thenano.yamibo.yamibo_app.model.page.OrderType
import me.thenano.yamibo.yamibo_app.model.page.PinnedItem
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.threadLinkForumId
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import kotlin.time.Duration.Companion.hours

internal class ForumPageCache(factory: DiskCacheFactory) {
    private val pages = factory.create<ForumPage>("forum_page", maxSize = 60, expiration = 2.hours)
    private val threadForums = factory.threadForums

    fun key(fid: ForumId, page: Int, filterType: FilterType?, orderType: OrderType?): String =
        "${fid.value}_${page}_${filterType?.id?.value ?: "all"}_${orderType?.filter ?: "default"}_${orderType?.orderBy ?: "default"}"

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
        // Pins, moved threads and related groups may be listed outside their owning forum.
        for (pin in pinnedItems) {
            if (pin is PinnedItem.Thread) threadLinkForumId(pin.url)?.let { put(pin.tid, ThreadForumInfo(it, title = pin.title)) }
        }
        for (thread in threads) {
            val board = thread.sourceForumId()
            if (board != null) put(thread.tid, ThreadForumInfo(board, thread.author?.uid, thread.title))
            else if (thread.hasMissingForumCounts()) put(thread.tid, ThreadForumInfo(forum.fid, isRedirect = true))
        }
    }

    private fun ForumPage.isValidFor(fid: ForumId) = forum.fid == fid && forum.name.isNotBlank()
}

fun ThreadSummary.sourceForumId(): ForumId? = fid?.takeIf { it.value > 0 } ?: threadLinkForumId(url)

// Discuz renders both counters as "-" when the row redirects to a moved thread.
fun ThreadSummary.hasMissingForumCounts() = replyCount == null && viewCount == null
