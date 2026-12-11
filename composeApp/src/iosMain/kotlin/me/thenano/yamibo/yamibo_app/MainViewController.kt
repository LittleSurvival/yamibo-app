@file:Suppress("FunctionName", "unused")

package me.thenano.yamibo.yamibo_app

import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.repository.servernotice.ForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.repository.servernotice.DefaultServerNoticeRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.ServerNoticeStore
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeUIViewController
import io.github.littlesurvival.YamiboClient
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import me.thenano.yamibo.yamibo_app.db.DatabaseFactory
import me.thenano.yamibo.yamibo_app.favorite.sync.FavoriteSyncRunner
import me.thenano.yamibo.yamibo_app.favorite.sync.IOSBackgroundTaskRepository
import me.thenano.yamibo.yamibo_app.favorite.updates.FavoriteUpdateRunner
import me.thenano.yamibo.yamibo_app.favorite.updates.IOSFavoriteUpdateScheduler
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackController
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.rememberRestorableNavigator
import me.thenano.yamibo.yamibo_app.network.IOSYamiboClientProvider
import me.thenano.yamibo.yamibo_app.notification.IOSMessageNotificationScheduler
import me.thenano.yamibo.yamibo_app.profile.settings.access.requestIOSNotificationAuthorizationIfNeeded
import me.thenano.yamibo.yamibo_app.profile.settings.access.IOSBackgroundAccessRepository
import me.thenano.yamibo.yamibo_app.profile.settings.backup.IOSBackupScheduler
import me.thenano.yamibo.yamibo_app.profile.settings.sign.IOSSignReminderScheduler
import me.thenano.yamibo.yamibo_app.repository.*
import me.thenano.yamibo.yamibo_app.repository.chapterstate.ChapterStateRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.sign.SignRepositoryImpl
import me.thenano.yamibo.yamibo_app.store.sign.DatabaseSignStatusStore
import me.thenano.yamibo.yamibo_app.repository.backup.BackupRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.appsync.AppSyncService
import me.thenano.yamibo.yamibo_app.repository.appsync.bookMarkRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.detailNoteRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.favoriteStoreRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.favoriteUpdateRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.operationRecordingSettingsStore
import me.thenano.yamibo.yamibo_app.repository.appsync.readHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.rssSearchSubscriptionRepository
import me.thenano.yamibo.yamibo_app.repository.chineseconversion.createChineseConversionRepository
import me.thenano.yamibo.yamibo_app.util.readerDownloadImageFetcher
import me.thenano.yamibo.yamibo_app.repository.download.DownloadRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.download.IOSDownloadStorageProvider
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteShareRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteSyncRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.contentcover.ContentCoverRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.font.DefaultFontRepository
import me.thenano.yamibo.yamibo_app.repository.font.IOSFontPlatform
import me.thenano.yamibo.yamibo_app.repository.appupdate.DefaultAppUpdateRepository
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.DefaultInAppLinkNavigationRepository
import me.thenano.yamibo.yamibo_app.repository.settings.AppSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.settings.MangaReaderSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.settings.NovelReaderSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.settings.SettingsImageReaderModeOverrideRepository
import me.thenano.yamibo.yamibo_app.repository.userspace.BlogRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.userspace.UserSpaceRepositoryImpl
import me.thenano.yamibo.yamibo_app.store.IOSCookieStore
import me.thenano.yamibo.yamibo_app.store.IOSForumFavoriteStore
import me.thenano.yamibo.yamibo_app.store.IOSUserStore
import me.thenano.yamibo.yamibo_app.store.settings.IOSSettingsStore
import me.thenano.yamibo.yamibo_app.update.IOSAppUpdatePlatform
import me.thenano.yamibo.yamibo_app.task.AppTaskManager
import me.thenano.yamibo.yamibo_app.util.state
import me.thenano.yamibo.yamibo_app.confirmation.AppConfirmationController
import me.thenano.yamibo.yamibo_app.appsync.IOSAppSyncBackgroundScheduler
import me.thenano.yamibo.yamibo_app.appsync.AppSyncLifecycleController
import me.thenano.yamibo.yamibo_app.appsync.attachIOSAppSyncLifecycle
import me.thenano.yamibo.yamibo_app.appsync.detachIOSAppSyncLifecycle

fun MainViewController() = ComposeUIViewController {
    /** Navigator Logic */
    val navigator = rememberRestorableNavigator()
    DisposableEffect(navigator) {
        me.thenano.yamibo.yamibo_app.navigation.NativeNavigationBridge.onBack = { navigator.dispatchBack() }
        me.thenano.yamibo.yamibo_app.navigation.NativeNavigationBridge.canGoBack = { navigator.stack.size > 1 }
        onDispose {
            me.thenano.yamibo.yamibo_app.navigation.NativeNavigationBridge.onBack = null
            me.thenano.yamibo.yamibo_app.navigation.NativeNavigationBridge.canGoBack = null
        }
    }
    val appCoroutineScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.Main) }
    val appFeedbackController = remember { AppFeedbackController() }
    val appConfirmationController = remember(appCoroutineScope) {
        AppConfirmationController(appCoroutineScope)
    }
    val appTaskManager = remember(appCoroutineScope, appFeedbackController) {
        AppTaskManager(appCoroutineScope, appFeedbackController)
    }
    DisposableEffect(appCoroutineScope, appFeedbackController, appConfirmationController) {
        onDispose {
            appConfirmationController.close()
            appFeedbackController.close()
            appCoroutineScope.cancel()
        }
    }

    /** Store Logic */
    val cookieStore = remember { IOSCookieStore() }
    val userStore = remember { IOSUserStore() }
    val forumFavoriteStore = remember { IOSForumFavoriteStore() }
    val rawSettingsStore = remember { IOSSettingsStore() }
    val errorMessages = remember {
        ForumErrorMessageResolver(
            DefaultServerNoticeRepository(
                ServerNoticeStore(rawSettingsStore),
            ),
        )
    }

    /** Repository Logic */
    val readyClient by produceState<YamiboClient?>(null, cookieStore) {
        value = IOSYamiboClientProvider.get(cookieStore)
    }
    val yamiboClient = readyClient ?: run {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return@ComposeUIViewController
    }
    val authRepository = remember { IOSAuthRepository(cookieStore, userStore, yamiboClient, forumFavoriteStore) }

    val dbFactory = remember { DatabaseFactory() }
    val appDatabase = remember { Database(dbFactory.createDriver()) }
    val appSyncService = remember {
        AppSyncService.createIfAvailable(
            db = appDatabase,
            settingsStore = rawSettingsStore,
            authRepository = authRepository,
        )
    }
    val settingsStore = remember {
        appSyncService.operationRecordingSettingsStore(appDatabase, rawSettingsStore)
    }
    val appSettingsRepository = remember { AppSettingsRepository(settingsStore) }
    val novelReaderSettingsRepository = remember { NovelReaderSettingsRepository(settingsStore) }
    val mangaReaderSettingsRepository = remember { MangaReaderSettingsRepository(settingsStore) }
    val imageReaderModeOverrideRepository = remember { SettingsImageReaderModeOverrideRepository(settingsStore) }
    remember(appSyncService, appSettingsRepository, novelReaderSettingsRepository, mangaReaderSettingsRepository) {
        appSyncService?.registerSyncableSettings(
            listOf(appSettingsRepository, novelReaderSettingsRepository, mangaReaderSettingsRepository),
        )
    }
    val fontRepository = remember {
        DefaultFontRepository(
            settingsStore = settingsStore,
            appSettingsRepository = appSettingsRepository,
            novelReaderSettingsRepository = novelReaderSettingsRepository,
            platform = IOSFontPlatform(),
        )
    }
    val diskCacheFactory = remember { 
        val paths = platform.Foundation.NSSearchPathForDirectoriesInDomains(
            platform.Foundation.NSCachesDirectory, 
            platform.Foundation.NSUserDomainMask, 
            true
        )
        val cacheDir = paths.first() as String
        me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory(dbFactory, cacheDirPath = cacheDir, database = appDatabase)
    }

    val forumRepository = remember {
        IOSForumRepository(cookieStore, yamiboClient, diskCacheFactory, forumFavoriteStore)
    }
    val threadRepository = remember { IOSThreadRepository(cookieStore, yamiboClient, diskCacheFactory) }
    val userSpaceRepository = remember { UserSpaceRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory) }
    val blogRepository = remember { BlogRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory) }
    val chineseConversionRepository = remember { createChineseConversionRepository() }
    val tagRepository = remember { IOSTagRepository(cookieStore, yamiboClient, diskCacheFactory) }
    val favoriteRepository = remember { appSyncService.favoriteStoreRepository(appDatabase) }
    val detailNoteRepository = remember { appSyncService.detailNoteRepository(appDatabase) }
    val bookMarkRepository = remember { appSyncService.bookMarkRepository(appDatabase) }
    val remoteFavoriteRepository = remember { IOSFavoriteRepository(cookieStore, yamiboClient) }
    val favoriteSyncRepository = remember {
        FavoriteSyncRepositoryImpl(
            db = appDatabase,
            authRepository = authRepository,
            favoriteRepository = remoteFavoriteRepository,
            localFavoriteRepository = favoriteRepository,
            threadRepository = threadRepository,
        )
    }
    val rssSearchSubscriptionRepository = remember {
        appSyncService.rssSearchSubscriptionRepository(
            db = appDatabase,
            authRepository = authRepository,
            forumRepository = forumRepository,
        )
    }
    val favoriteShareRepository = remember {
        FavoriteShareRepositoryImpl(
            favoriteRepository = favoriteRepository,
            rssRepository = rssSearchSubscriptionRepository,
        )
    }
    val favoriteUpdateRepository = remember {
        appSyncService.favoriteUpdateRepository(
            db = appDatabase,
            localFavoriteRepository = favoriteRepository,
            threadRepository = threadRepository,
            tagRepository = tagRepository,
            rssSearchSubscriptionRepository = rssSearchSubscriptionRepository,
        )
    }
    val backgroundTaskRepository = remember { IOSBackgroundTaskRepository(favoriteSyncRepository) }
    val favoriteSyncRunner = remember {
        FavoriteSyncRunner(
            repository = favoriteSyncRepository,
            backgroundTaskRepository = backgroundTaskRepository,
            prepareRemoteAccess = {
                when (val result = remoteFavoriteRepository.fetchFavorites()) {
                    is YamiboResult.Success -> null
                    else -> i18n(result.message())
                }
            },
        )
    }
    val favoriteUpdateScheduler = remember { IOSFavoriteUpdateScheduler(favoriteUpdateRepository) }
    val favoriteUpdateRunner = remember {
        FavoriteUpdateRunner(
            repository = favoriteUpdateRepository,
            scheduler = favoriteUpdateScheduler,
            prepareRemoteAccess = {
                when (val result = remoteFavoriteRepository.fetchFavorites()) {
                    is YamiboResult.Success -> null
                    else -> i18n(result.message())
                }
            },
        )
    }
    val backupStorageProvider = remember { IOSBackupStorageProvider(appSettingsRepository) }
    val backupRepository = remember {
        BackupRepositoryImpl(
            db = appDatabase,
            settingsStore = settingsStore,
            settingsRegistries = listOf(appSettingsRepository, novelReaderSettingsRepository, mangaReaderSettingsRepository),
            storageProvider = backupStorageProvider,
            appVersionCode = AppVersion.VersionCode.toInt(),
        )
    }
    remember(appSyncService, backupRepository) {
        appSyncService?.registerLocalSnapshotSource(backupRepository)
    }
    val imageContext = coil3.compose.LocalPlatformContext.current
    val downloadStorage = remember { IOSDownloadStorageProvider(appSettingsRepository) }
    val downloadRepository = remember {
        DownloadRepositoryImpl(
            settingsStore = rawSettingsStore,
            accountId = userStore::currentUid,
            accessRevision = { UserStore.accountRevision + appSettingsRepository.backupFolderRevision },
            threadRepository = threadRepository,
            tagRepository = tagRepository,
            rssRepository = rssSearchSubscriptionRepository,
            storageProvider = downloadStorage,
            database = diskCacheFactory.database,
            cacheDirectory = diskCacheFactory.rootCacheDir / "downloads",
            imageFetcher = readerDownloadImageFetcher(imageContext) { cookieStore.load().orEmpty() },
        )
    }
    LaunchedEffect(downloadRepository) {
        androidx.compose.runtime.withFrameNanos { }
        downloadRepository.preloadStoredIndexKey(downloadStorage::hasOfflineLibrary)
    }
    // Verify the shelf while the explicitly requested offline reader is being composed.
    LaunchedEffect(navigator, downloadRepository) {
        snapshotFlow { (navigator.stack.lastOrNull() as? IThreadReaderScreen)?.offlineOnly == true }
            .collect { offline -> if (offline) downloadRepository.prepareOfflineReader() }
    }
    val backupScheduler = remember { IOSBackupScheduler() }
    val appSyncBackgroundScheduler = remember { IOSAppSyncBackgroundScheduler() }
    val appSyncLifecycleController = remember(appSyncService, appSyncBackgroundScheduler) {
        AppSyncLifecycleController(appSyncService, appSyncBackgroundScheduler)
    }
    DisposableEffect(appSyncLifecycleController) {
        attachIOSAppSyncLifecycle(appSyncLifecycleController)
        onDispose { detachIOSAppSyncLifecycle(appSyncLifecycleController) }
    }
    androidx.compose.runtime.LaunchedEffect(backupRepository) {
        diskCacheFactory.backupStorageUsageProvider = { backupRepository.getBackupStorageBytes() }
    }
    val backgroundAccessRepository = remember { IOSBackgroundAccessRepository() }
    val novelCacheRepository = remember { IOSNovelThreadCacheRepository(diskCacheFactory) }
    val inAppLinkNavigationRepository = remember {
        DefaultInAppLinkNavigationRepository(threadRepository, novelCacheRepository) { fid ->
            appSettingsRepository.forumReadingMode(fid).getValue()
        }
    }
    val readHistoryRepository = remember {
        appSyncService.readHistoryRepository(IOSReadHistoryRepository(appDatabase))
    }
    val chapterStateRepository = remember { ChapterStateRepositoryImpl(appDatabase) }
    val contentCoverRepository = remember {
        ContentCoverRepositoryImpl(appDatabase)
    }
    val signRepository = remember {
        SignRepositoryImpl(
            signStatusStore = DatabaseSignStatusStore(appDatabase),
            authRepository = authRepository,
            appSettingsRepository = appSettingsRepository,
            yamiboClient = yamiboClient,
        )
    }
    val themeRepository = remember { IOSThemeRepository() }
    val signReminderScheduler = remember { IOSSignReminderScheduler() }
    val appUpdateRepository = remember {
        DefaultAppUpdateRepository(
            appSettingsRepository = appSettingsRepository,
            platform = IOSAppUpdatePlatform(),
        )
    }
    val messageNotificationScheduler = remember { IOSMessageNotificationScheduler() }

    /** Provide Repositories */
    CompositionLocalProvider(
        LocalAppCoroutineScope provides appCoroutineScope,
        LocalAppFeedbackController provides appFeedbackController,
        LocalAppConfirmationController provides appConfirmationController,
        LocalAppTaskManager provides appTaskManager,
        LocalNavigator provides navigator,
        LocalAuthRepository provides authRepository,
        LocalAppSyncService provides appSyncService,
        LocalAppSyncBackgroundScheduler provides appSyncBackgroundScheduler,
        LocalAppUpdateRepository provides appUpdateRepository,
        LocalForumErrorMessageResolver provides errorMessages,
        LocalForumRepository provides forumRepository,
        LocalThreadRepository provides threadRepository,
        LocalInAppLinkNavigationRepository provides inAppLinkNavigationRepository,
        LocalUserSpaceRepository provides userSpaceRepository,
        LocalBlogRepository provides blogRepository,
        LocalBackupRepository provides backupRepository,
        LocalBackupScheduler provides backupScheduler,
        LocalDownloadRepository provides downloadRepository,
        LocalChineseConversionRepository provides chineseConversionRepository,
        LocalDetailNoteRepository provides detailNoteRepository,
        LocalBookMarkRepository provides bookMarkRepository,
        LocalFavoriteRepository provides favoriteRepository,
        LocalFavoriteShareRepository provides favoriteShareRepository,
        LocalRemoteFavoriteRepository provides remoteFavoriteRepository,
        LocalFavoriteSyncRepository provides favoriteSyncRepository,
        LocalFavoriteSyncRunner provides favoriteSyncRunner,
        LocalFavoriteUpdateRepository provides favoriteUpdateRepository,
        LocalFavoriteUpdateRunner provides favoriteUpdateRunner,
        LocalRssSearchSubscriptionRepository provides rssSearchSubscriptionRepository,
        LocalFontRepository provides fontRepository,
        LocalBackgroundAccessRepository provides backgroundAccessRepository,
        LocalNovelThreadCacheRepository provides novelCacheRepository,
        LocalReadHistoryRepository provides readHistoryRepository,
        LocalChapterStateRepository provides chapterStateRepository,
        LocalContentCoverRepository provides contentCoverRepository,
        LocalSignRepository provides signRepository,
        LocalThemeRepository provides themeRepository,
        LocalTagRepository provides tagRepository,
        LocalAppSettingsRepository provides appSettingsRepository,
        LocalDiskCacheFactory provides diskCacheFactory,
        LocalNovelReaderSettingsRepository provides novelReaderSettingsRepository,
        LocalMangaReaderSettingsRepository provides mangaReaderSettingsRepository,
        LocalImageReaderModeOverrideRepository provides imageReaderModeOverrideRepository,
        LocalSignReminderScheduler provides signReminderScheduler,
    ) {
        val messageNotificationEnabled = appSettingsRepository.messageNotificationEnabled.state()
        val messageNotificationInterval = appSettingsRepository.messageNotificationInterval.state()

        androidx.compose.runtime.LaunchedEffect(messageNotificationEnabled, messageNotificationInterval) {
            messageNotificationScheduler.setEnabled(
                enabled = messageNotificationEnabled,
                interval = messageNotificationInterval,
            )
            if (messageNotificationEnabled) requestIOSNotificationAuthorizationIfNeeded()
        }
        YamiboWafRecoveryRoot(yamiboClient) {
            App()
        }
    }
}
