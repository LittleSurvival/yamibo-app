package me.thenano.yamibo.yamibo_app.favorite.updates

import android.content.Context
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.db.DatabaseFactory
import me.thenano.yamibo.yamibo_app.network.AndroidYamiboClientProvider
import me.thenano.yamibo.yamibo_app.repository.*
import me.thenano.yamibo.yamibo_app.repository.appsync.AppSyncService
import me.thenano.yamibo.yamibo_app.repository.appsync.favoriteStoreRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.favoriteUpdateRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.rssSearchSubscriptionRepository
import me.thenano.yamibo.yamibo_app.repository.forum.ForumRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.tag.TagRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.thread.ThreadRepositoryImpl
import me.thenano.yamibo.yamibo_app.store.AndroidCookieStore
import me.thenano.yamibo.yamibo_app.store.AndroidForumFavoriteStore
import me.thenano.yamibo.yamibo_app.store.AndroidUserStore
import me.thenano.yamibo.yamibo_app.store.settings.AndroidSettingsStore

internal object AndroidFavoriteUpdateSupport {
    fun createRepository(context: Context): FavoriteUpdateRepository {
        val appContext = context.applicationContext
        val dbFactory = DatabaseFactory(appContext)
        val cookieStore = AndroidCookieStore(appContext)
        val userStore = AndroidUserStore(appContext)
        val forumFavoriteStore = AndroidForumFavoriteStore(appContext)
        val yamiboClient = AndroidYamiboClientProvider.get(cookieStore)
        val diskCacheFactory = DiskCacheFactory(
            dbFactory = dbFactory,
            cacheDirPath = appContext.cacheDir.absolutePath,
        )
        val db = Database(dbFactory.createDriver())
        val authRepository = AndroidAuthRepository(cookieStore, userStore, yamiboClient, forumFavoriteStore)
        val appSyncService = AppSyncService.createIfAvailable(
            db = db,
            settingsStore = AndroidSettingsStore(appContext),
            authRepository = authRepository,
        )
        val forumRepository = ForumRepositoryImpl(
            cookieStore,
            yamiboClient,
            diskCacheFactory,
            forumFavoriteStore,
        )
        return appSyncService.favoriteUpdateRepository(
            db = db,
            localFavoriteRepository = appSyncService.favoriteStoreRepository(db),
            threadRepository = ThreadRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory),
            tagRepository = TagRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory),
            rssSearchSubscriptionRepository = appSyncService.rssSearchSubscriptionRepository(
                db = db,
                authRepository = authRepository,
                forumRepository = forumRepository,
            ),
        )
    }
}
