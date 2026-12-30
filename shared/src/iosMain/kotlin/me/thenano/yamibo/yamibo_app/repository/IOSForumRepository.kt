package me.thenano.yamibo.yamibo_app.repository

import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.SearchId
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
import me.thenano.yamibo.yamibo_app.util.auth.setNativeCookies
import kotlin.time.Duration.Companion.hours

class IOSForumRepository(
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
        yamiboClient.setNativeCookies(session)
        return homeLoader.fetch(
            session = session,
            request = { yamiboClient.loadHome() },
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
        yamiboClient.setNativeCookies(session)
        val result = yamiboClient.loadBoard(fid, filterType, orderType, page)
        if (readerAccessScope(session) != readerAccessScope(cookieStore.load().orEmpty())) return loginRequired()
        return forumCache.store(forumCache.key(fid, page, filterType, orderType), fid, session, result)
    }

    override suspend fun fetchSearch(
        query: String,
        forumId: ForumId?,
        formHash: FormHash
    ): YamiboResult<SearchPage> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        return yamiboClient.searchThreads(query, forumId, formHash)
    }

    override suspend fun fetchSearchById(
        query: String,
        searchId: SearchId,
        page: Int
    ): YamiboResult<SearchPage> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        return yamiboClient.searchResults(query, searchId, page)
    }

    override suspend fun addFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<AddFavoriteResult> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
        val result = yamiboClient.addForumFavorite(forumId, formHash)
        if (result is YamiboResult.Success) {
            forumFavoriteStore.upsert(forumId, result.value.favId)
        }
        return result
    }

    override suspend fun removeFavorite(forumId: ForumId, formHash: FormHash): YamiboResult<String> {
        yamiboClient.setNativeCookies(cookieStore.load() ?: "")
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
