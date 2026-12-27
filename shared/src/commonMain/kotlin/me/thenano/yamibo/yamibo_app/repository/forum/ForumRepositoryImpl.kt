package me.thenano.yamibo.yamibo_app.repository.forum

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.FavoriteType
import io.github.littlesurvival.dto.page.ForumPage
import io.github.littlesurvival.dto.page.HomePage
import io.github.littlesurvival.dto.page.SearchPage
import io.github.littlesurvival.dto.payload.DeleteFavoritePayload
import io.github.littlesurvival.dto.payload.FavoritePayload
import io.github.littlesurvival.dto.payload.SearchPayload
import io.github.littlesurvival.dto.query.AddFavoriteQuery
import io.github.littlesurvival.dto.query.DeleteFavoriteQuery
import io.github.littlesurvival.dto.query.FavoriteQuery
import io.github.littlesurvival.dto.query.ForumFilter
import io.github.littlesurvival.dto.query.ForumOrder
import io.github.littlesurvival.dto.query.ForumQuery
import io.github.littlesurvival.dto.query.SearchQuery
import io.github.littlesurvival.dto.response.FavoriteResponse
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumFilterTypeId
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.SearchId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.repository.ForumRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.invalidRequest
import me.thenano.yamibo.yamibo_app.repository.servernotice.loginRequired
import me.thenano.yamibo.yamibo_app.repository.thread.readerAccessScope
import me.thenano.yamibo.yamibo_app.store.auth.CookieStore
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies
import kotlin.time.Duration.Companion.hours

class ForumRepositoryImpl(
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
        yamiboClient.home.space.favorite.get(FavoriteQuery(FavoriteType.Forum, page))
    }

    override val favoriteForums = forumFavoriteStore.favorites

    override suspend fun fetchHomePage(): YamiboResult<HomePage> {
        val session = cookieStore.load().orEmpty()
        yamiboClient.setNativeCookies(session)
        return homeLoader.fetch(
            session = session,
            request = { awaitHomeRequest { yamiboClient.forum.index.get() } },
            onValidated = favoriteSynchronizer::applyHomePage,
        )
    }

    override suspend fun fetchForum(
        fid: ForumId,
        page: Int,
        filterType: ForumFilterTypeId?,
        orderType: ForumOrder?,
    ): YamiboResult<ForumPage> {
        val session = cookieStore.load().orEmpty()
        yamiboClient.setNativeCookies(session)
        if (fid.value <= 0 || page < 1) return invalidRequest()
        val filter = when {
            filterType != null -> ForumFilter.Type
            orderType != null -> ForumFilter.Order
            else -> null
        }
        val result = yamiboClient.forum.forumdisplay.get(ForumQuery(fid, page, filter, orderType, filterType))
        if (readerAccessScope(session) != readerAccessScope(cookieStore.load().orEmpty())) return loginRequired()
        if (result !is YamiboResult.Success) return result
        val actualPage = result.value.pagination.page
        return forumCache.store(forumCache.key(fid, actualPage, filterType, orderType), fid, session, result)
    }

    override suspend fun fetchSearch(
        query: String,
        forumId: ForumId?,
        formHash: FormHash
    ): YamiboResult<SearchPage> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        if (query.isBlank() || formHash.value.isBlank() || (forumId != null && forumId.value <= 0)) return invalidRequest()
        return yamiboClient.search.forum.post(SearchPayload(formHash, query, forumId))
    }

    override suspend fun fetchSearchById(
        searchId: SearchId,
        page: Int
    ): YamiboResult<SearchPage> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        if (searchId.value <= 0 || page < 1) return invalidRequest()
        return yamiboClient.search.forum.get(SearchQuery(searchId, page))
    }

    override suspend fun addFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<FavoriteResponse> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        if (forumId.value <= 0 || formHash.value.isBlank()) return invalidRequest()
        val result = yamiboClient.home.spacecp.favorite.post(
            AddFavoriteQuery(FavoriteTarget.Forum(forumId)), FavoritePayload(formHash),
        )
        if (result is YamiboResult.Success) {
            forumFavoriteStore.upsert(forumId, result.value.favoriteId)
        }
        return result
    }

    override suspend fun removeFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<String> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        if (formHash.value.isBlank()) return invalidRequest()
        return favoriteSynchronizer.removeFavorite(forumId) { favoriteId ->
            yamiboClient.home.spacecp.favorite.post(
                DeleteFavoriteQuery(favoriteId), DeleteFavoritePayload(formHash),
            ).mapSuccess { it.message }
        }
    }

    override fun getCachedHomePage(): HomePage? = homeLoader.cached()

    override fun getCachedForumPage(
        fid: ForumId,
        page: Int,
        filterType: ForumFilterTypeId?,
        orderType: ForumOrder?,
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
