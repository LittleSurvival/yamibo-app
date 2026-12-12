package me.thenano.yamibo.yamibo_app.repository

import me.thenano.yamibo.yamibo_app.repository.forum.SmartComicCatalog

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.FilterType
import io.github.littlesurvival.dto.page.AddFavoriteResult
import io.github.littlesurvival.dto.page.FavoriteType
import io.github.littlesurvival.dto.page.ForumPage
import io.github.littlesurvival.dto.page.HomePage
import io.github.littlesurvival.dto.page.OrderType
import io.github.littlesurvival.dto.page.SearchPage
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.SearchId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.repository.forum.ForumFavoriteSynchronizer
import me.thenano.yamibo.yamibo_app.repository.forum.HomePageLoader
import me.thenano.yamibo.yamibo_app.repository.forum.ForumPageCache
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import kotlin.time.Duration.Companion.hours

import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory

class AndroidForumRepository(
    private val cookieStore: CookieStore,
    private val yamiboClient: YamiboClient,
    diskCacheFactory: DiskCacheFactory,
    private val forumFavoriteStore: ForumFavoriteStore,
) : ForumRepository {

    override val smartComics = SmartComicCatalog(diskCacheFactory)
    private val homeCache = diskCacheFactory.create<HomePage>("home_page", maxSize = 1, expiration = 12.hours)
    private val homeLoader = HomePageLoader(homeCache)
    private val forumCache = ForumPageCache(diskCacheFactory)
    private val favoriteSynchronizer = ForumFavoriteSynchronizer(forumFavoriteStore) { page ->
        yamiboClient.fetchFavoritePage(type = FavoriteType.Forum, page = page)
    }

    override val favoriteForums = forumFavoriteStore.favorites

    override suspend fun fetchHomePage(): YamiboResult<HomePage> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return homeLoader.fetch(
            request = { awaitHomeRequest { yamiboClient.fetchHomePage() } },
            onValidated = favoriteSynchronizer::applyHomePage,
        )
    }

    override suspend fun fetchForum(
        fid: ForumId,
        page: Int,
        filterType: FilterType?,
        orderType: OrderType?,
    ): YamiboResult<ForumPage> {
        val session = cookieStore.load().orEmpty()
        yamiboClient.setCookie(session)
        val result = yamiboClient.fetchForumById(fid, filterType, orderType, page)

        return forumCache.store(forumCacheKey(fid, page, filterType, orderType), fid, session, result)
    }

    override suspend fun fetchSearch(
        query: String,
        forumId: ForumId?,
        formHash: FormHash
    ): YamiboResult<SearchPage> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return yamiboClient.fetchSearch(query, forumId, formHash)
    }

    override suspend fun fetchSearchById(
        query: String,
        searchId: SearchId,
        page: Int
    ): YamiboResult<SearchPage> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return yamiboClient.fetchSearchById(query, searchId, page)
    }

    override suspend fun addFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<AddFavoriteResult> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        val result = yamiboClient.fetchAddFavorite(forumId, formHash)
        if (result is YamiboResult.Success) {
            forumFavoriteStore.upsert(forumId, result.value.favId)
        }
        return result
    }

    override suspend fun removeFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<String> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return favoriteSynchronizer.removeFavorite(forumId) { favoriteId ->
            yamiboClient.fetchRemoveFavorite(favoriteId, formHash)
        }
    }

    override fun getCachedHomePage(): HomePage? = homeLoader.cached()

    override fun getCachedForumPage(
        fid: ForumId,
        page: Int,
        filterType: FilterType?,
        orderType: OrderType?,
    ): ForumPage? =
        forumCache.get(forumCacheKey(fid, page, filterType, orderType), fid, cookieStore.load().orEmpty())

    private fun forumCacheKey(
        fid: ForumId,
        page: Int,
        filterType: FilterType?,
        orderType: OrderType?,
    ): String = ForumRepository.ForumCacheKey(
        fid = fid.value,
        page = page,
        filterTypeId = filterType?.id?.value,
        orderFilter = orderType?.filter,
        orderBy = orderType?.orderBy,
    ).toCacheKey()
}

// Ktor Android closes a partially read response synchronously on the cancelling thread.
// Keep header setup in the caller, but never let Activity disposal close a socket on Main.
// Only the SDK call is isolated. Validation and cache writes stay in the caller's job.
private suspend fun <T> awaitHomeRequest(fetch: suspend () -> T): T {
    currentCoroutineContext().ensureActive()
    val request = CoroutineScope(Dispatchers.IO).async(start = CoroutineStart.UNDISPATCHED) { fetch() }
    try {
        val result = request.await()
        currentCoroutineContext().ensureActive()
        return result
    } finally {
        if (!request.isCompleted) {
            withContext(NonCancellable + Dispatchers.IO) { request.cancelAndJoin() }
        }
    }
}
