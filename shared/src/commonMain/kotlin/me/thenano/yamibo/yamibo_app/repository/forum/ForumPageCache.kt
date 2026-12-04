package me.thenano.yamibo.yamibo_app.repository.forum

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.page.ForumPage
import io.github.littlesurvival.dto.page.PinnedItem
import io.github.littlesurvival.dto.value.ForumId
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.core.cache.ThreadForumInfo
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.threadLinkForumId
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import kotlin.time.Duration.Companion.hours

internal class ForumPageCache(factory: DiskCacheFactory) {
    private val pages = factory.create<ForumPage>("forum_page", maxSize = 60, expiration = 2.hours)
    private val threadForums = factory.threadForums

    fun get(key: String, fid: ForumId, session: String): ForumPage? {
        val scope = readerAccessScope(session)
        val scopedKey = "${key}_$scope"
        val page = pages.get(scopedKey) ?: return null
        if (page.isValidFor(fid)) return page.also { rememberThreads(scope, it, restored = true) }
        pages.remove(scopedKey)
        return null
    }

    fun store(key: String, fid: ForumId, session: String, result: YamiboResult<ForumPage>): YamiboResult<ForumPage> =
        result.flatMapSuccess { page ->
            if (!page.isValidFor(fid)) return@flatMapSuccess YamiboResult.Failure("版塊資料不完整，請重試")
            val scope = readerAccessScope(session)
            pages.set("${key}_$scope", page)
            rememberThreads(scope, page, restored = false)
            YamiboResult.Success(page)
        }

    private fun rememberThreads(scope: String, page: ForumPage, restored: Boolean) {
        val entries = buildMap {
            // Global pins can appear on several boards. Only their own link can identify the board.
            for (pin in page.pinnedItems) {
                if (pin is PinnedItem.Thread) threadLinkForumId(pin.url)?.let { put(pin.tid, ThreadForumInfo(it, title = pin.title)) }
            }
            for (thread in page.threads) {
                val board = thread.fid?.takeIf { it.value > 0 } ?: threadLinkForumId(thread.url) ?: page.forum.fid
                put(thread.tid, ThreadForumInfo(board, thread.author?.uid, thread.title))
            }
        }
        threadForums.rememberListed(scope, entries, restored)
    }

    private fun ForumPage.isValidFor(fid: ForumId) = forum.fid == fid && forum.name.isNotBlank()
}
