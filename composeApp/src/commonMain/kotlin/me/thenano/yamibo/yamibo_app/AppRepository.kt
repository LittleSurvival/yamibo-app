package me.thenano.yamibo.yamibo_app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import me.thenano.yamibo.yamibo_app.appsync.AppSyncBackgroundScheduler
import me.thenano.yamibo.yamibo_app.confirmation.AppConfirmationController
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.favorite.sync.FavoriteSyncRunner
import me.thenano.yamibo.yamibo_app.favorite.updates.FavoriteUpdateRunner
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackController
import me.thenano.yamibo.yamibo_app.profile.settings.access.BackgroundAccessRepository
import me.thenano.yamibo.yamibo_app.profile.settings.backup.BackupScheduler
import me.thenano.yamibo.yamibo_app.profile.settings.sign.SignReminderScheduler
import me.thenano.yamibo.yamibo_app.repository.AppUpdateRepository
import me.thenano.yamibo.yamibo_app.repository.AuthRepository
import me.thenano.yamibo.yamibo_app.repository.BackupRepository
import me.thenano.yamibo.yamibo_app.repository.BlogRepository
import me.thenano.yamibo.yamibo_app.repository.BookMarkRepository
import me.thenano.yamibo.yamibo_app.repository.ChapterStateRepository
import me.thenano.yamibo.yamibo_app.repository.ChineseConversionRepository
import me.thenano.yamibo.yamibo_app.repository.ContentCoverRepository
import me.thenano.yamibo.yamibo_app.repository.DetailNoteRepository
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteShareRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteStoreRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteSyncRepository
import me.thenano.yamibo.yamibo_app.repository.FavoriteUpdateRepository
import me.thenano.yamibo.yamibo_app.repository.FontRepository
import me.thenano.yamibo.yamibo_app.repository.ForumRepository
import me.thenano.yamibo.yamibo_app.repository.InAppLinkNavigationRepository
import me.thenano.yamibo.yamibo_app.repository.ReadHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.RssSearchSubscriptionRepository
import me.thenano.yamibo.yamibo_app.repository.SignRepository
import me.thenano.yamibo.yamibo_app.repository.TagRepository
import me.thenano.yamibo.yamibo_app.repository.ThreadRepository
import me.thenano.yamibo.yamibo_app.repository.UserSpaceRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.AppSyncService
import me.thenano.yamibo.yamibo_app.repository.appsync.bookMarkRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.detailNoteRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.favoriteStoreRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.favoriteUpdateRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.readHistoryRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.rssSearchSubscriptionRepository
import me.thenano.yamibo.yamibo_app.repository.chapterstate.ChapterStateRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.contentcover.ContentCoverRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteShareRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteSyncRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.favorite.ShelfRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.ForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.repository.settings.AppSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.settings.ImageReaderModeOverrideRepository
import me.thenano.yamibo.yamibo_app.repository.settings.MangaReaderSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.settings.NovelReaderSettingsRepository
import me.thenano.yamibo.yamibo_app.repository.settings.SettingsImageReaderModeOverrideRepository
import me.thenano.yamibo.yamibo_app.store.forum.ForumFavoriteStore
import me.thenano.yamibo.yamibo_app.store.settings.SettingsStore
import me.thenano.yamibo.yamibo_app.task.AppTaskManager

val LocalAppCoroutineScope =
    compositionLocalOf<CoroutineScope> { error("LocalAppCoroutineScope not provided") }

val LocalAppFeedbackController =
    compositionLocalOf<AppFeedbackController> { error("LocalAppFeedbackController not provided") }

val LocalAppConfirmationController =
    compositionLocalOf<AppConfirmationController> { error("LocalAppConfirmationController not provided") }

val LocalAppTaskManager =
    compositionLocalOf<AppTaskManager> { error("LocalAppTaskManager not provided") }

val LocalAuthRepository =
    compositionLocalOf<AuthRepository> { error("LocalAuthRepository not provided") }

val LocalAppSyncService =
    compositionLocalOf<AppSyncService?> { null }

val LocalAppSyncBackgroundScheduler =
    compositionLocalOf<AppSyncBackgroundScheduler?> { null }

val LocalAppUpdateRepository =
    compositionLocalOf<AppUpdateRepository> { error("LocalAppUpdateRepository not provided") }

val LocalForumErrorMessageResolver =
    compositionLocalOf<ForumErrorMessageResolver> { error("LocalForumErrorMessageResolver not provided") }

val LocalForumRepository =
    compositionLocalOf<ForumRepository> { error("LocalForumRepository not provided") }

val LocalThreadRepository =
    compositionLocalOf<ThreadRepository> { error("LocalThreadRepository not provided") }

val LocalInAppLinkNavigationRepository =
    compositionLocalOf<InAppLinkNavigationRepository> { error("LocalInAppLinkNavigationRepository not provided") }

val LocalUserSpaceRepository =
    compositionLocalOf<UserSpaceRepository> { error("LocalUserSpaceRepository not provided") }

val LocalBlogRepository =
    compositionLocalOf<BlogRepository> { error("LocalBlogRepository not provided") }

val LocalBackupRepository =
    compositionLocalOf<BackupRepository> { error("LocalBackupRepository not provided") }

val LocalBackupScheduler =
    compositionLocalOf<BackupScheduler> { error("LocalBackupScheduler not provided") }

val LocalDownloadRepository =
    compositionLocalOf<DownloadRepository> { error("LocalDownloadRepository not provided") }

val LocalSignReminderScheduler =
    compositionLocalOf<SignReminderScheduler> { error("LocalSignReminderScheduler not provided") }

val LocalChineseConversionRepository =
    compositionLocalOf<ChineseConversionRepository> { error("LocalChineseConversionRepository not provided") }

val LocalContentCoverRepository =
    compositionLocalOf<ContentCoverRepository> { error("LocalContentCoverRepository not provided") }

val LocalDetailNoteRepository =
    compositionLocalOf<DetailNoteRepository> { error("LocalDetailNoteRepository not provided") }

val LocalBookMarkRepository =
    compositionLocalOf<BookMarkRepository> { error("LocalBookMarkRepository not provided") }

val LocalChapterStateRepository =
    compositionLocalOf<ChapterStateRepository> { error("LocalChapterStateRepository not provided") }

val LocalShelfRepository =
    compositionLocalOf<ShelfRepository> { error("LocalShelfRepository not provided") }

val LocalWebsiteFavoriteRepository =
    compositionLocalOf<FavoriteRepository> { error("LocalWebsiteFavoriteRepository not provided") }
val LocalFavoriteRepository =
    compositionLocalOf<FavoriteStoreRepository> { error("LocalFavoriteRepository not provided") }

val LocalFavoriteShareRepository =
    compositionLocalOf<FavoriteShareRepository> { error("LocalFavoriteShareRepository not provided") }

val LocalFavoriteSyncRepository =
    compositionLocalOf<FavoriteSyncRepository> { error("LocalFavoriteSyncRepository not provided") }

val LocalFavoriteSyncRunner =
    compositionLocalOf<FavoriteSyncRunner> { error("LocalFavoriteSyncRunner not provided") }

val LocalFavoriteUpdateRepository =
    compositionLocalOf<FavoriteUpdateRepository> { error("LocalFavoriteUpdateRepository not provided") }

val LocalFavoriteUpdateRunner =
    compositionLocalOf<FavoriteUpdateRunner> { error("LocalFavoriteUpdateRunner not provided") }

val LocalRssSearchSubscriptionRepository =
    compositionLocalOf<RssSearchSubscriptionRepository> { error("LocalRssSearchSubscriptionRepository not provided") }

val LocalFontRepository =
    compositionLocalOf<FontRepository> { error("LocalFontRepository not provided") }

val LocalBackgroundAccessRepository =
    compositionLocalOf<BackgroundAccessRepository> { error("LocalBackgroundAccessRepository not provided") }

val LocalReadHistoryRepository =
    compositionLocalOf<ReadHistoryRepository> { error("LocalReadHistoryRepository not provided") }

val LocalSignRepository =
    compositionLocalOf<SignRepository> { error("LocalSignRepository not provided") }

val LocalTagRepository =
    compositionLocalOf<TagRepository> { error("LocalTagRepository not provided") }

val LocalAppSettingsRepository =
    compositionLocalOf<AppSettingsRepository> { error("LocalAppSettingsRepository not provided") }

val LocalNovelReaderSettingsRepository =
    compositionLocalOf<NovelReaderSettingsRepository> { error("LocalNovelReaderSettingsRepository not provided") }

val LocalMangaReaderSettingsRepository =
    compositionLocalOf<MangaReaderSettingsRepository> { error("LocalMangaReaderSettingsRepository not provided") }

val LocalImageReaderModeOverrideRepository =
    compositionLocalOf<ImageReaderModeOverrideRepository> { error("LocalImageReaderModeOverrideRepository not provided") }

val LocalDiskCacheFactory =
    compositionLocalOf<DiskCacheFactory> { error("LocalDiskCacheFactory not provided") }

/** Screen-independent resources owned by a single app window. */
internal class AppWindowServices {
    val appCoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val appFeedbackController = AppFeedbackController()
    val appConfirmationController = AppConfirmationController(appCoroutineScope)
    val appTaskManager = AppTaskManager(appCoroutineScope, appFeedbackController)

    fun close() {
        appConfirmationController.close()
        appFeedbackController.close()
        appCoroutineScope.cancel()
    }
}

@Composable
internal fun rememberAppWindowServices(): AppWindowServices {
    val window = remember { AppWindowServices() }
    DisposableEffect(window) { onDispose { window.close() } }
    return window
}

internal class ReaderSettings(store: SettingsStore) {
    val appSettingsRepository = AppSettingsRepository(store)
    val novelReaderSettingsRepository = NovelReaderSettingsRepository(store)
    val mangaReaderSettingsRepository = MangaReaderSettingsRepository(store)
    val imageReaderModeOverrideRepository = SettingsImageReaderModeOverrideRepository(store)
    val registries = listOf(appSettingsRepository, novelReaderSettingsRepository, mangaReaderSettingsRepository)
}

/** Construct the same local repositories, including the operation-recording decorators, on both platforms. */
internal class AppRepositories(
    appDatabase: Database,
    val appSyncService: AppSyncService?,
    val authRepository: AuthRepository,
    val forumRepository: ForumRepository,
    val threadRepository: ThreadRepository,
    val tagRepository: TagRepository,
    val remoteFavoriteRepository: FavoriteRepository,
    forumFavoriteStore: ForumFavoriteStore,
) {
    val shelfRepository = ShelfRepository(authRepository, forumFavoriteStore)
    val favoriteRepository = appSyncService.favoriteStoreRepository(appDatabase)
    val detailNoteRepository = appSyncService.detailNoteRepository(appDatabase)
    val bookMarkRepository = appSyncService.bookMarkRepository(appDatabase)
    val readHistoryRepository = appSyncService.readHistoryRepository(appDatabase)
    val chapterStateRepository = ChapterStateRepositoryImpl(appDatabase)
    val favoriteSyncRepository = FavoriteSyncRepositoryImpl(
        db = appDatabase,
        authRepository = authRepository,
        favoriteRepository = remoteFavoriteRepository,
        localFavoriteRepository = favoriteRepository,
        threadRepository = threadRepository,
    )
    val rssSearchSubscriptionRepository = appSyncService.rssSearchSubscriptionRepository(
        db = appDatabase,
        authRepository = authRepository,
        forumRepository = forumRepository,
    )
    val favoriteShareRepository = FavoriteShareRepositoryImpl(
        favoriteRepository = favoriteRepository,
        rssRepository = rssSearchSubscriptionRepository,
    )
    val favoriteUpdateRepository = appSyncService.favoriteUpdateRepository(
        db = appDatabase,
        localFavoriteRepository = favoriteRepository,
        threadRepository = threadRepository,
        tagRepository = tagRepository,
        rssSearchSubscriptionRepository = rssSearchSubscriptionRepository,
    )
    val contentCoverRepository = ContentCoverRepositoryImpl(appDatabase)
}

@Composable
internal fun ProvideAppRepositories(
    window: AppWindowServices,
    settings: ReaderSettings,
    repositories: AppRepositories,
    vararg platform: ProvidedValue<*>,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalAppCoroutineScope provides window.appCoroutineScope,
        LocalAppFeedbackController provides window.appFeedbackController,
        LocalAppConfirmationController provides window.appConfirmationController,
        LocalAppTaskManager provides window.appTaskManager,
        LocalAuthRepository provides repositories.authRepository,
        LocalAppSyncService provides repositories.appSyncService,
        LocalForumRepository provides repositories.forumRepository,
        LocalThreadRepository provides repositories.threadRepository,
        LocalDetailNoteRepository provides repositories.detailNoteRepository,
        LocalBookMarkRepository provides repositories.bookMarkRepository,
        LocalReadHistoryRepository provides repositories.readHistoryRepository,
        LocalChapterStateRepository provides repositories.chapterStateRepository,
        LocalShelfRepository provides repositories.shelfRepository,
        LocalWebsiteFavoriteRepository provides repositories.remoteFavoriteRepository,
        LocalFavoriteRepository provides repositories.favoriteRepository,
        LocalFavoriteShareRepository provides repositories.favoriteShareRepository,
        LocalFavoriteSyncRepository provides repositories.favoriteSyncRepository,
        LocalFavoriteUpdateRepository provides repositories.favoriteUpdateRepository,
        LocalRssSearchSubscriptionRepository provides repositories.rssSearchSubscriptionRepository,
        LocalContentCoverRepository provides repositories.contentCoverRepository,
        LocalTagRepository provides repositories.tagRepository,
        LocalAppSettingsRepository provides settings.appSettingsRepository,
        LocalNovelReaderSettingsRepository provides settings.novelReaderSettingsRepository,
        LocalMangaReaderSettingsRepository provides settings.mangaReaderSettingsRepository,
        LocalImageReaderModeOverrideRepository provides settings.imageReaderModeOverrideRepository,
        *platform,
        content = content,
    )
}
