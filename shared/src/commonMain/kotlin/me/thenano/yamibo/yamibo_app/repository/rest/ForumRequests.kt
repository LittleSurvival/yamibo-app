package me.thenano.yamibo.yamibo_app.repository.rest

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.SearchId
import io.github.littlesurvival.dto.value.ThreadId
import io.github.littlesurvival.rest.forum.forumdisplay.ForumDisplayQuery
import io.github.littlesurvival.rest.forum.forumdisplay.ForumFilter
import io.github.littlesurvival.rest.forum.forumdisplay.ForumOrder
import io.github.littlesurvival.rest.model.ForumDisplayResponse
import io.github.littlesurvival.rest.model.ForumIndexItem
import io.github.littlesurvival.rest.model.ForumThread
import io.github.littlesurvival.rest.model.SwiperItem
import io.github.littlesurvival.rest.search.forum.SearchRequest
import io.github.littlesurvival.rest.search.forum.SearchResponse
import io.ktor.http.Url
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.model.ForumSummary
import me.thenano.yamibo.yamibo_app.model.ThreadSummary
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.page.FilterType
import me.thenano.yamibo.yamibo_app.model.page.ForumCategory
import me.thenano.yamibo.yamibo_app.model.page.ForumPage
import me.thenano.yamibo.yamibo_app.model.page.HomePage
import me.thenano.yamibo.yamibo_app.model.page.OrderType
import me.thenano.yamibo.yamibo_app.model.page.PinnedItem
import me.thenano.yamibo.yamibo_app.model.page.SearchPage
import me.thenano.yamibo.yamibo_app.model.page.SwiperImages
import me.thenano.yamibo.yamibo_app.repository.forum.ForumFavoriteSynchronizer
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl

private fun ForumIndexItem.summary() = ForumSummary(
    fid, name.readerText(), url, description.readerText().takeIf(String::isNotBlank), todayPosts, threads, iconUrl = iconUrl.ifBlank { null },
)

private val bannerThread = Regex("""/thread-(\d+)(?:-\d+)*\.html""")

/** Discuz block images use attachment-relative paths, even when the API emits an absolute URL. */
internal fun SwiperItem.toBanner(): SwiperImages? {
    val image = imageUrl?.takeIf(String::isNotBlank)?.let(::normalizeYamiboUrl) ?: return null
    val banner = when {
        image.startsWith("https://bbs.yamibo.com/block/") || image.startsWith("http://bbs.yamibo.com/block/") ->
            "https://bbs.yamibo.com/data/attachment/block/" + image.substringAfter("/block/")
        else -> image
    }
    val target = tid.takeIf { it.value > 0 } ?: linkUrl?.takeIf { hasLink }?.let { link ->
        val url = runCatching { Url(normalizeYamiboUrl(link)) }.getOrNull() ?: return@let null
        if (url.host != "bbs.yamibo.com") return@let null
        val raw = if (url.encodedPath == "/forum.php" && url.parameters["mod"] == "viewthread") {
            url.parameters["tid"]
        } else bannerThread.matchEntire(url.encodedPath)?.groupValues?.get(1)
        raw?.toIntOrNull()?.takeIf { it > 0 }?.let(::ThreadId)
    }
    return SwiperImages(banner, target)
}

internal suspend fun YamiboClient.loadHome(): YamiboResult<HomePage> = forum.index.get().mapSuccess { index ->
    val unread = if (index.viewer.isLoggedIn) {
        (home.spacecp.appsession.get() as? YamiboResult.Success)?.value
            ?.takeIf { it.user?.uid == index.viewer.uid }?.unread
    } else null
    HomePage(
        swiperImages = if (index.mobileSwiper.visible) index.mobileSwiper.items.mapNotNull { it.toBanner() } else emptyList(),
        categories = buildList {
            if (index.favoriteForums.isNotEmpty()) {
                add(ForumCategory(ForumFavoriteSynchronizer.FAVORITE_FORUM_CATEGORY_TITLE, index.favoriteForums.map { it.summary() }))
            }
            index.categories.forEach { category ->
                add(ForumCategory(category.name.readerText(), category.forums.map { it.summary() }))
            }
        },
        hasNewMessage = unread?.pm == true || unread?.notice == true,
    )
}

internal suspend fun YamiboClient.loadBoard(
    fid: ForumId,
    filter: FilterType?,
    order: OrderType?,
    page: Int,
): YamiboResult<ForumPage> {
    if (fid.value <= 0 || page < 1) return invalidRequest()
    val typeId = filter?.id?.takeIf { it.value > 0 }
    val sort = when (order?.orderBy) {
        "dateline" -> ForumOrder.Created
        "views" -> ForumOrder.Views
        "replies" -> ForumOrder.Replies
        "lastpost" -> ForumOrder.LastPost
        else -> null
    }
    val selector = when {
        typeId != null -> ForumFilter.Type
        sort != null -> ForumFilter.Order
        else -> null
    }
    return forum.forumdisplay.get(ForumDisplayQuery(fid, page, selector, sort, typeId)).flatMapSuccess { response ->
        if (response.forum.fid != fid || response.pagination.page != page || !response.permissions.canView) {
            YamiboResult.Failure(i18n("版塊資料不完整，請重試"))
        } else YamiboResult.Success(response.toBoard())
    }
}

private fun ForumDisplayResponse.toBoard() = ForumPage(
    forum = ForumSummary(
        forum.fid, forum.name.readerText(), "forum.php?mod=forumdisplay&fid=${forum.fid.value}",
        forum.descriptionHtml.readerText(), forum.stats.todayPosts, forum.stats.threads,
    ),
    pinnedItems = buildList {
        announcement?.takeIf { it.displayedOnThisPage }?.let { add(PinnedItem.Announcement(it.subject.readerText(), it.url)) }
        threads.filter { it.isSticky }.forEach { add(PinnedItem.Thread(it.tid, it.subject.readerText(), it.url)) }
    },
    subForums = subforums.map { ForumSummary(it.fid, it.name.readerText(), it.url, it.descriptionHtml.readerText(), it.todayPosts, it.threads, iconUrl = it.icon) },
    filterTypes = forum.threadTypes.map { FilterType(it.name, it.id) },
    orderType = listOf(
        OrderType(i18n("最新回覆"), "orderby", "lastpost"),
        OrderType(i18n("最新發表"), "orderby", "dateline"),
        OrderType(i18n("回覆最多"), "orderby", "replies"),
        OrderType(i18n("瀏覽最多"), "orderby", "views"),
    ),
    threads = threads.filterNot { it.isSticky }.map { it.summary() },
    pageNav = pagination.toPageNav(),
    canPostThread = viewer.isLoggedIn && permissions.canPostThread,
)

private fun ForumThread.summary() = ThreadSummary(
    tid = tid,
    title = subject.readerText(),
    fid = fid,
    hasPoll = special == 1,
    url = url,
    author = if (anonymous) null else listedAuthor(authorid, author),
    replyCount = replies,
    viewCount = views,
    tag = threadTypeName.ifBlank { null },
    lastUpdate = TimeInfo(lastpost, epoch = lastpostTimestamp),
)

internal suspend fun YamiboClient.searchThreads(query: String, fid: ForumId?, hash: FormHash): YamiboResult<SearchPage> {
    if (query.isBlank() || hash.value.isBlank() || (fid != null && fid.value <= 0)) return invalidRequest()
    return search.forum.post(SearchRequest(hash, query, fid)).mapSuccess { it.toSearchPage(query) }
}

internal suspend fun YamiboClient.searchResults(query: String, id: SearchId, page: Int): YamiboResult<SearchPage> {
    if (id.value <= 0 || page < 1) return invalidRequest()
    return search.forum.get(id, page).mapSuccess { it.toSearchPage(query) }
}

private fun SearchResponse.toSearchPage(fallbackQuery: String) = SearchPage(
    searchId, query.ifBlank { fallbackQuery }, forumId, threads.map { it.toThreadSummary() },
    pagination.total ?: threads.size, pagination.toPageNav(),
)

internal fun invalidRequest() = YamiboResult.Failure(i18n("請求參數無效"))
