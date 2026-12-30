package me.thenano.yamibo.yamibo_app.favorite.updates

import android.content.Context
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.db.DatabaseFactory
import me.thenano.yamibo.yamibo_app.network.AndroidYamiboClientProvider
import me.thenano.yamibo.yamibo_app.repository.*
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteStoreRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteUpdateRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.rss.RssSearchSubscriptionRepositoryImpl
import me.thenano.yamibo.yamibo_app.store.AndroidCookieStore
import me.thenano.yamibo.yamibo_app.store.AndroidForumFavoriteStore
import me.thenano.yamibo.yamibo_app.store.AndroidUserStore

internal object AndroidFavoriteUpdateSupport {
    fun createRepository(context: Context): FavoriteUpdateRepository {
        val appContext = context.applicationContext
        val dbFactory = DatabaseFactory(appContext)
        val cookieStore = AndroidCookieStore(appContext)
        val userStore = AndroidUserStore(appContext)
        val forumFavoriteStore = AndroidForumFavoriteStore(appContext)
        val yamiboClient = AndroidYamiboClientProvider.get(appContext)
        val diskCacheFactory = DiskCacheFactory(
            dbFactory = dbFactory,
            cacheDirPath = appContext.cacheDir.absolutePath,
        )
        val db = Database(dbFactory.createDriver())
        val authRepository = AndroidAuthRepository(cookieStore, userStore, yamiboClient, forumFavoriteStore)
        val forumRepository = AndroidForumRepository(
            cookieStore,
            yamiboClient,
            diskCacheFactory,
            forumFavoriteStore,
        )
        return FavoriteUpdateRepositoryImpl(
            db = db,
            localFavoriteRepository = FavoriteStoreRepositoryImpl(db),
            threadRepository = AndroidThreadRepository(cookieStore, yamiboClient, diskCacheFactory),
            tagRepository = AndroidTagRepository(cookieStore, yamiboClient, diskCacheFactory),
            rssSearchSubscriptionRepository = RssSearchSubscriptionRepositoryImpl(
                db = db,
                authRepository = authRepository,
                forumRepository = forumRepository,
            ),
        )
    }
}
