package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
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
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.model.page.AddFavoriteResult
import me.thenano.yamibo.yamibo_app.model.page.FavoriteType
import me.thenano.yamibo.yamibo_app.model.page.FilterType
import me.thenano.yamibo.yamibo_app.model.page.ForumPage
import me.thenano.yamibo.yamibo_app.model.page.HomePage
import me.thenano.yamibo.yamibo_app.model.page.OrderType
import me.thenano.yamibo.yamibo_app.model.page.SearchPage
import me.thenano.yamibo.yamibo_app.repository.forum.ForumFavoriteSynchronizer
import me.thenano.yamibo.yamibo_app.repository.forum.ForumPageCache
import me.thenano.yamibo.yamibo_app.repository.forum.HomePageLoader
import me.thenano.yamibo.yamibo_app.repository.forum.SmartComicCatalog
import me.thenano.yamibo.yamibo_app.repository.rest.addForumFavorite
import me.thenano.yamibo.yamibo_app.repository.rest.deleteFavorite
import me.thenano.yamibo.yamibo_app.repository.rest.loadBoard
import me.thenano.yamibo.yamibo_app.repository.rest.loadFavorites
import me.thenano.yamibo.yamibo_app.repository.rest.loadHome
import me.thenano.yamibo.yamibo_app.repository.rest.loginRequired
import me.thenano.yamibo.yamibo_app.repository.rest.searchResults
import me.thenano.yamibo.yamibo_app.repository.rest.searchThreads
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import kotlin.time.Duration.Companion.hours

class AndroidForumRepository(
    private val cookieStore: CookieStore,
    private val yamiboClient: YamiboClient,
    diskCacheFactory: DiskCacheFactory,
    private val forumFavoriteStore: ForumFavoriteStore,
) : ForumRepository {

    override val smartComics = SmartComicCatalog(diskCacheFactory)
    private val homeCache = diskCacheFactory.create<HomePage>("home_page", maxSize = 1, expiration = 12.hours)
    private val homeLoader = HomePageLoader(homeCache, cookieStore)
    private val forumCache = ForumPageCache(diskCacheFactory)
    private val favoriteSynchronizer = ForumFavoriteSynchronizer(forumFavoriteStore) { page ->
        yamiboClient.loadFavorites(type = FavoriteType.Forum, page = page)
    }

    override val favoriteForums = forumFavoriteStore.favorites

    override suspend fun fetchHomePage(): YamiboResult<HomePage> {
        val session = cookieStore.load().orEmpty()
        yamiboClient.setCookie(session)
        return homeLoader.fetch(
            session = session,
            request = { awaitHomeRequest { yamiboClient.loadHome() } },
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
        val result = yamiboClient.loadBoard(fid, filterType, orderType, page)
        if (readerAccessScope(session) != readerAccessScope(cookieStore.load().orEmpty())) return loginRequired()
        return forumCache.store(forumCache.key(fid, page, filterType, orderType), fid, session, result)
    }

    override suspend fun fetchSearch(
        query: String,
        forumId: ForumId?,
        formHash: FormHash
    ): YamiboResult<SearchPage> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return yamiboClient.searchThreads(query, forumId, formHash)
    }

    override suspend fun fetchSearchById(
        query: String,
        searchId: SearchId,
        page: Int
    ): YamiboResult<SearchPage> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return yamiboClient.searchResults(query, searchId, page)
    }

    override suspend fun addFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<AddFavoriteResult> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        val result = yamiboClient.addForumFavorite(forumId, formHash)
        if (result is YamiboResult.Success) {
            forumFavoriteStore.upsert(forumId, result.value.favId)
        }
        return result
    }

    override suspend fun removeFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<String> {
        yamiboClient.setCookie(cookieStore.load() ?: "")
        return favoriteSynchronizer.removeFavorite(forumId) { favoriteId ->
            yamiboClient.deleteFavorite(favoriteId, formHash)
        }
    }

    override fun getCachedHomePage(): HomePage? = homeLoader.cached()

    override fun getCachedForumPage(
        fid: ForumId,
        page: Int,
        filterType: FilterType?,
        orderType: OrderType?,
    ): ForumPage? =
        forumCache.get(forumCache.key(fid, page, filterType, orderType), fid, cookieStore.load().orEmpty())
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
