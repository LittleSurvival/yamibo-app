package me.thenano.yamibo.yamibo_app.favorite.sync

import android.content.Context
import me.thenano.yamibo.yamibo_app.Database
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.db.DatabaseFactory
import me.thenano.yamibo.yamibo_app.network.AndroidYamiboClientProvider
import me.thenano.yamibo.yamibo_app.repository.AndroidAuthRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteSyncRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.AppSyncService
import me.thenano.yamibo.yamibo_app.repository.appsync.favoriteStoreRepository
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteSyncRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.thread.ThreadRepositoryImpl
import me.thenano.yamibo.yamibo_app.store.AndroidCookieStore
import me.thenano.yamibo.yamibo_app.store.AndroidUserStore
import me.thenano.yamibo.yamibo_app.store.settings.AndroidSettingsStore

internal object AndroidFavoriteSyncSupport {
    fun createRepository(context: Context): FavoriteSyncRepository {
        val appContext = context.applicationContext
        val cookieStore = AndroidCookieStore(appContext)
        val userStore = AndroidUserStore(appContext)
        val yamiboClient = AndroidYamiboClientProvider.get(cookieStore)
        val authRepository = AndroidAuthRepository(cookieStore, userStore, yamiboClient)
        val dbFactory = DatabaseFactory(appContext)
        val diskCacheFactory = DiskCacheFactory(
            dbFactory = dbFactory,
            cacheDirPath = appContext.cacheDir.absolutePath,
        )
        val db = Database(dbFactory.createDriver())
        val appSyncService = AppSyncService.createIfAvailable(
            db = db,
            settingsStore = AndroidSettingsStore(appContext),
            authRepository = authRepository,
        )
        return FavoriteSyncRepositoryImpl(
            db = db,
            authRepository = authRepository,
            favoriteRepository = FavoriteRepositoryImpl(cookieStore, yamiboClient),
            localFavoriteRepository = appSyncService.favoriteStoreRepository(db),
            threadRepository = ThreadRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory),
        )
    }
}
