package me.thenano.yamibo.yamibo_app.repository.forum

import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.rest.forum.viewthread.comiccatalog.ComicCatalogResponse
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.model.ThreadSummary
import me.thenano.yamibo.yamibo_app.model.YamiboRoute
import me.thenano.yamibo.yamibo_app.repository.rest.readerText

/** The catalog has no uploader field. Keep known metadata without assigning the seed's author to other chapters. */
internal suspend fun collectComicCatalog(
    board: ForumId,
    seed: ThreadId,
    metadata: List<ThreadSummary>,
    fetch: suspend (Int) -> YamiboResult<ComicCatalogResponse>,
): YamiboResult<ComicSearchPages> {
    val known = metadata.filter { it.fid == null || it.fid == board }.associateBy { it.tid }
    val chapters = mutableListOf<ThreadSummary>()
    val seen = mutableSetOf<ThreadId>()
    var total: Int? = null
    var pageSize: Int? = null
    var truncated = false
    var page = 1
    fun incomplete() = YamiboResult.Failure(i18n("無法載入閱讀目錄"))
    while (true) {
        val data = when (val result = fetch(page)) {
            is YamiboResult.Success -> result.value
            is YamiboResult.Failure -> return result
            is YamiboResult.ApiFailure -> return result
            is YamiboResult.WafChallenge -> return result
        }
        val nav = data.pagination
        if (data.fid != board || data.seedTid != seed || data.orderType != 0 || nav.page != page ||
            nav.pageSize <= 0 || nav.totalItems <= 0 || nav.totalPages != (nav.totalItems - 1) / nav.pageSize + 1 ||
            (pageSize != null && nav.pageSize != pageSize) || (total != null && total != nav.totalItems) ||
            data.chapters.size != minOf(nav.pageSize, nav.totalItems - chapters.size)
        ) return incomplete()

        pageSize = nav.pageSize
        total = nav.totalItems
        truncated = truncated || data.scanTruncated
        for (chapter in data.chapters) {
            val id = chapter.tid
            val title = chapter.title.readerText()
            if (id.value <= 0 || title.isBlank() || chapter.number != chapters.size + 1 || !seen.add(id)) return incomplete()
            chapters += known[id]?.copy(title = title, fid = board)
                ?: ThreadSummary(id, title, board, hasPoll = false, url = YamiboRoute.Thread(id).build())
        }
        if (page == nav.totalPages) break
        page++
    }
    if (seed !in seen) return incomplete()
    val warning = if (truncated) i18n("目前找到 {} 話，目錄尚未確認完整", chapters.size) else null
    return YamiboResult.Success(ComicSearchPages(chapters, warning, fromCatalog = true))
}
