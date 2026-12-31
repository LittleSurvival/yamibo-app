package me.thenano.yamibo.yamibo_app

import io.github.littlesurvival.dto.value.*
import me.thenano.yamibo.yamibo_app.message.*
import me.thenano.yamibo.yamibo_app.navigation.IInAppLinkResolvingScreen
import me.thenano.yamibo.yamibo_app.userspace.*
import me.thenano.yamibo.yamibo_app.repository.settings.AppThemeScheme
import me.thenano.yamibo.yamibo_app.repository.settings.AppUpdateLaunchCheckThreshold
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen
import me.thenano.yamibo.yamibo_app.thread.editor.IForumEditorScreen
import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.*
import me.thenano.yamibo.yamibo_app.appsync.AndroidAppSyncBackgroundScheduler
import me.thenano.yamibo.yamibo_app.appsync.AndroidAppSyncLifecycleBridge
import me.thenano.yamibo.yamibo_app.appsync.AppSyncLifecycleController
import me.thenano.yamibo.yamibo_app.core.cache.DiskCacheFactory
import me.thenano.yamibo.yamibo_app.crash.AndroidCrashReport
import me.thenano.yamibo.yamibo_app.crash.CrashReportActivity
import me.thenano.yamibo.yamibo_app.db.DatabaseFactory
import me.thenano.yamibo.yamibo_app.download.AndroidDownloadBackgroundController
import me.thenano.yamibo.yamibo_app.favorite.sync.AndroidAppForegroundTracker
import me.thenano.yamibo.yamibo_app.favorite.sync.AndroidBackgroundTaskRepository
import me.thenano.yamibo.yamibo_app.favorite.sync.FavoriteSyncRunner
import me.thenano.yamibo.yamibo_app.favorite.updates.AndroidFavoriteUpdateScheduler
import me.thenano.yamibo.yamibo_app.favorite.updates.FavoriteUpdateRunner
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.rememberRestorableNavigator
import me.thenano.yamibo.yamibo_app.network.AndroidServerNoticeProvider
import me.thenano.yamibo.yamibo_app.network.AndroidYamiboClientProvider
import me.thenano.yamibo.yamibo_app.notification.AndroidMessageNotificationScheduler
import me.thenano.yamibo.yamibo_app.notification.dismissActiveMessageNotification
import me.thenano.yamibo.yamibo_app.notification.dismissActiveSignReminder
import me.thenano.yamibo.yamibo_app.notification.requestOpenMessageCenterFromNotification
import me.thenano.yamibo.yamibo_app.profile.settings.access.AndroidBackgroundAccessRepository
import me.thenano.yamibo.yamibo_app.profile.settings.backup.AndroidBackupScheduler
import me.thenano.yamibo.yamibo_app.profile.settings.sign.AndroidSignReminderScheduler
import me.thenano.yamibo.yamibo_app.repository.*
import me.thenano.yamibo.yamibo_app.repository.appsync.*
import me.thenano.yamibo.yamibo_app.repository.appupdate.DefaultAppUpdateRepository
import me.thenano.yamibo.yamibo_app.repository.backup.BackupRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.chineseconversion.createChineseConversionRepository
import me.thenano.yamibo.yamibo_app.repository.download.AndroidDownloadStorageProvider
import me.thenano.yamibo.yamibo_app.repository.download.DownloadRuntime
import me.thenano.yamibo.yamibo_app.repository.favorite.FavoriteRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.font.AndroidFontPlatform
import me.thenano.yamibo.yamibo_app.repository.font.DefaultFontRepository
import me.thenano.yamibo.yamibo_app.repository.forum.ForumRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.DefaultInAppLinkNavigationRepository
import me.thenano.yamibo.yamibo_app.repository.servernotice.ForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.repository.sign.SignRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.tag.TagRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.thread.ThreadRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.userspace.BlogRepositoryImpl
import me.thenano.yamibo.yamibo_app.repository.userspace.UserSpaceRepositoryImpl
import me.thenano.yamibo.yamibo_app.store.AndroidCookieStore
import me.thenano.yamibo.yamibo_app.store.AndroidForumFavoriteStore
import me.thenano.yamibo.yamibo_app.store.AndroidUserStore
import me.thenano.yamibo.yamibo_app.store.settings.AndroidSettingsStore
import me.thenano.yamibo.yamibo_app.store.sign.DatabaseSignStatusStore
import me.thenano.yamibo.yamibo_app.update.AndroidAppUpdatePlatform
import me.thenano.yamibo.yamibo_app.util.readerDownloadImageFetcher
import me.thenano.yamibo.yamibo_app.util.state
import kotlin.time.Duration.Companion.milliseconds

class MainActivity : ComponentActivity() {
    var lastBackTime = 0L
    private val fixtureRequest = androidx.compose.runtime.mutableStateOf<android.content.Intent?>(null)

    override fun onStart() {
        super.onStart()
        AndroidAppForegroundTracker.markForeground(true)
        AndroidAppSyncLifecycleBridge.onActivityStarted()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        fixtureRequest.value = intent
        handleIntent(intent)
    }

    private fun handleIntent(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra(EXTRA_FROM_NOTIFICATION_SIGN_IN, false) == true) {
            dismissActiveSignReminder(this)
            showSignWebViewTrigger.value = true
            intent.putExtra(EXTRA_FROM_NOTIFICATION_SIGN_IN, false)
        }
        if (intent?.getBooleanExtra(EXTRA_FROM_MESSAGE_NOTIFICATION, false) == true) {
            dismissActiveMessageNotification(this)
            requestOpenMessageCenterFromNotification()
            intent.putExtra(EXTRA_FROM_MESSAGE_NOTIFICATION, false)
        }
    }

    override fun onStop() {
        AndroidAppSyncLifecycleBridge.onActivityStopped(isChangingConfigurations)
        AndroidAppForegroundTracker.markForeground(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        handleIntent(intent)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            val pending = withContext(Dispatchers.IO) { AndroidCrashReport.hasPending(applicationContext) }
            if (pending && !isFinishing) {
                lifecycle.withResumed {
                    startActivity(android.content.Intent(this@MainActivity, CrashReportActivity::class.java))
                }
            }
        }
        setContent {
            val context = LocalContext.current
            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission(),
            ) { }

            /** Navigator Logic */
            val navigator = rememberRestorableNavigator()
            val windowServices = rememberAppWindowServices()
            DisposableEffect(navigator) {
                val callback = onBackPressedDispatcher.addCallback(this@MainActivity) {
                    val exitInterval = 2000L // 2 seconds
                    if (navigator.dispatchBack()) return@addCallback

                    val now = System.currentTimeMillis()
                    if (now - lastBackTime < exitInterval) {
                        Logger.i(
                            "AndroidBackHandler",
                            "Double Tapped(Interval=${now - lastBackTime}) , Exit."
                        )
                        finish()
                    } else {
                        lastBackTime = now
                        Toast.makeText(this@MainActivity, i18n("再按一次退出應用"), Toast.LENGTH_SHORT).show()
                    }
                }
                onDispose { callback.remove() }
            }
            /** Store Logic */
            val appContext = context.applicationContext
            val cookieStore = remember { AndroidCookieStore(appContext).apply {
                save("EeqY_2132_auth=local-fixture; EeqY_2132_saltkey=demo")
            } }
            val userStore = remember { AndroidUserStore(appContext) }
            val forumFavoriteStore = remember { AndroidForumFavoriteStore(appContext) }
            val rawSettingsStore = remember { AndroidSettingsStore(appContext) }
            val errorMessages = remember {
                ForumErrorMessageResolver(
                    AndroidServerNoticeProvider.get(context),
                )
            }

            /** Repository Logic */
            val yamiboClient = remember { AndroidYamiboClientProvider.get(cookieStore) }
            val authRepository = remember {
                AndroidAuthRepository(cookieStore, userStore, yamiboClient, forumFavoriteStore)
            }
            val dbFactory = remember { DatabaseFactory(appContext) }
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
            val readerSettings = remember { ReaderSettings(settingsStore) }
            val appSettingsRepository = readerSettings.appSettingsRepository
            remember(appSettingsRepository) {
                appSettingsRepository.signInLaunchReminderEnabled.setValue(false)
                appSettingsRepository.appUpdateLaunchCheckThreshold.setValue(AppUpdateLaunchCheckThreshold.MANUAL)
                appSettingsRepository.themeScheme.setValue(
                    if (intent.getBooleanExtra("dark", false)) AppThemeScheme.CLASSIC_BLACK else AppThemeScheme.DEFAULT
                )
            }
            val novelReaderSettingsRepository = readerSettings.novelReaderSettingsRepository
            val mangaReaderSettingsRepository = readerSettings.mangaReaderSettingsRepository
            DisposableEffect(
                appSyncService,
                appSettingsRepository,
                novelReaderSettingsRepository,
                mangaReaderSettingsRepository,
            ) {
                appSyncService?.registerSyncableSettings(
                    readerSettings.registries,
                )
                onDispose { }
            }
            @SuppressLint("RememberReturnType")
            val fontRepository = remember {
                DefaultFontRepository(
                    settingsStore = settingsStore,
                    appSettingsRepository = appSettingsRepository,
                    novelReaderSettingsRepository = novelReaderSettingsRepository,
                    platform = AndroidFontPlatform(context),
                )
            }
            val diskCacheFactory = remember {
                DiskCacheFactory(
                    dbFactory,
                    cacheDirPath = context.cacheDir.absolutePath,
                    database = appDatabase,
                )
            }
            
            val forumRepository = remember {
                ForumRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory, forumFavoriteStore)
            }
            val threadRepository = remember { ThreadRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory) }
            val userSpaceRepository = remember { UserSpaceRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory, userStore::currentUid) }
            val blogRepository = remember { BlogRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory, userStore::currentUid) }
            val chineseConversionRepository = remember { createChineseConversionRepository() }
            val tagRepository = remember { TagRepositoryImpl(cookieStore, yamiboClient, diskCacheFactory) }
            val remoteFavoriteRepository = remember { FavoriteRepositoryImpl(cookieStore, yamiboClient, forumFavoriteStore) }
            val repositories = remember {
                AppRepositories(
                    appDatabase, appSyncService, authRepository, forumRepository,
                    threadRepository, tagRepository, remoteFavoriteRepository, forumFavoriteStore,
                )
            }
            val favoriteSyncRepository = repositories.favoriteSyncRepository
            val favoriteUpdateRepository = repositories.favoriteUpdateRepository
            val rssSearchSubscriptionRepository = repositories.rssSearchSubscriptionRepository
            val backgroundTaskRepository = remember { AndroidBackgroundTaskRepository(context) }
            @SuppressLint("RememberReturnType")
            val favoriteSyncRunner = remember {
                FavoriteSyncRunner(
                    repository = favoriteSyncRepository,
                    backgroundTaskRepository = backgroundTaskRepository,
                    prepareRemoteAccess = {
                        when (val result = remoteFavoriteRepository.fetchFavorites()) {
                            is YamiboResult.Success -> null
                            else -> i18n(errorMessages.resolve(result))
                        }
                    },
                )
            }
            val favoriteUpdateScheduler = remember { AndroidFavoriteUpdateScheduler(context) }
            @SuppressLint("RememberReturnType")
            val favoriteUpdateRunner = remember {
                FavoriteUpdateRunner(
                    repository = favoriteUpdateRepository,
                    scheduler = favoriteUpdateScheduler,
                    prepareRemoteAccess = {
                        when (val result = remoteFavoriteRepository.fetchFavorites()) {
                            is YamiboResult.Success -> null
                            else -> i18n(errorMessages.resolve(result))
                        }
                    },
                )
            }
            val backupStorageProvider = remember { AndroidBackupStorageProvider(context, appSettingsRepository) }
            val backupRepository = remember {
                BackupRepositoryImpl(
                    db = appDatabase,
                    settingsStore = settingsStore,
                    settingsRegistries = readerSettings.registries,
                    storageProvider = backupStorageProvider,
                    appVersionCode = AppVersion.VersionCode.toInt(),
                )
            }
            DisposableEffect(appSyncService, backupRepository) {
                appSyncService?.registerLocalSnapshotSource(backupRepository)
                onDispose { }
            }
            val appSyncBackgroundScheduler = remember {
                AndroidAppSyncBackgroundScheduler(context)
            }
            @SuppressLint("RememberReturnType")
            val appSyncLifecycleController = remember(
                appSyncService,
                appSyncBackgroundScheduler,
            ) {
                AppSyncLifecycleController(appSyncService, appSyncBackgroundScheduler)
            }
            DisposableEffect(appSyncLifecycleController) {
                AndroidAppSyncLifecycleBridge.attach(appSyncLifecycleController)
                onDispose {
                    AndroidAppSyncLifecycleBridge.detach(appSyncLifecycleController)
                }
            }
            val downloadRepository = remember {
                DownloadRuntime.acquire(
                    settings = appSettingsRepository,
                    settingsStore = rawSettingsStore,
                    accountId = userStore::currentUid,
                    threadRepository = threadRepository,
                    tagRepository = tagRepository,
                    rssRepository = rssSearchSubscriptionRepository,
                    createStorage = { folderUri -> AndroidDownloadStorageProvider(appContext, folderUri) },
                    database = diskCacheFactory.database,
                    cacheDirectory = diskCacheFactory.rootCacheDir / "downloads",
                    createImageFetcher = { readerDownloadImageFetcher(appContext) { cookieStore.load().orEmpty() } },
                    backgroundController = AndroidDownloadBackgroundController(appContext),
                )
            }
            val backupScheduler = remember { AndroidBackupScheduler(context) }
            val signReminderScheduler = remember { AndroidSignReminderScheduler(context) }
            val messageNotificationScheduler = remember { AndroidMessageNotificationScheduler(context) }
            LaunchedEffect(backupRepository) {
                diskCacheFactory.backupStorageUsageProvider = { backupRepository.getBackupStorageBytes() }
            }
            val backgroundAccessRepository = remember { AndroidBackgroundAccessRepository(context) }
            val inAppLinkNavigationRepository = remember {
                DefaultInAppLinkNavigationRepository(threadRepository, userStore::currentUid) { fid ->
                    appSettingsRepository.forumReadingMode(fid).getValue()
                }
            }
            val signRepository = remember {
                SignRepositoryImpl(
                    signStatusStore = DatabaseSignStatusStore(appDatabase),
                    authRepository = authRepository,
                )
            }
            val appUpdateRepository = remember {
                DefaultAppUpdateRepository(
                    appSettingsRepository = appSettingsRepository,
                    platform = AndroidAppUpdatePlatform(context),
                )
            }

            /** Provide Repositories */
            ProvideAppRepositories(
                windowServices, readerSettings, repositories,
                LocalNavigator provides navigator,
                LocalAppSyncBackgroundScheduler provides appSyncBackgroundScheduler,
                LocalAppUpdateRepository provides appUpdateRepository,
                LocalForumErrorMessageResolver provides errorMessages,
                LocalInAppLinkNavigationRepository provides inAppLinkNavigationRepository,
                LocalUserSpaceRepository provides userSpaceRepository,
                LocalBlogRepository provides blogRepository,
                LocalBackupRepository provides backupRepository,
                LocalBackupScheduler provides backupScheduler,
                LocalDownloadRepository provides downloadRepository,
                LocalChineseConversionRepository provides chineseConversionRepository,
                LocalFavoriteSyncRunner provides favoriteSyncRunner,
                LocalFavoriteUpdateRunner provides favoriteUpdateRunner,
                LocalFontRepository provides fontRepository,
                LocalBackgroundAccessRepository provides backgroundAccessRepository,
                LocalSignRepository provides signRepository,
                LocalDiskCacheFactory provides diskCacheFactory,
                LocalSignReminderScheduler provides signReminderScheduler,
            ) {
                val favoriteUpdateInterval = appSettingsRepository.favoriteUpdateInterval.state()
                val backupInterval = appSettingsRepository.backupInterval.state()
                val signReminderFrequency = appSettingsRepository.signInReminderFrequency.state()
                val messageNotificationEnabled = appSettingsRepository.messageNotificationEnabled.state()
                val messageNotificationInterval = appSettingsRepository.messageNotificationInterval.state()
                
                LaunchedEffect(favoriteUpdateInterval) {
                    delay(1_200.milliseconds)
                    favoriteUpdateRunner.schedulePeriodicUpdate(favoriteUpdateInterval)
                }
                LaunchedEffect(backupInterval) {
                    delay(1_200.milliseconds)
                    backupScheduler.schedule(backupInterval)
                }
                LaunchedEffect(signReminderFrequency) {
                    delay(1_200.milliseconds)
                    signReminderScheduler.schedule(signReminderFrequency)
                }
                LaunchedEffect(messageNotificationEnabled, messageNotificationInterval) {
                    delay(1_200.milliseconds)
                    messageNotificationScheduler.setEnabled(
                        enabled = messageNotificationEnabled,
                        interval = messageNotificationInterval,
                    )
                }
                LaunchedEffect(Unit) {
                    delay(1_200.milliseconds)
                    if (
                        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                YamiboWafRecoveryRoot(yamiboClient) {
                    App()
                    LaunchedEffect(fixtureRequest.value) {
                        val direct = intent.getStringExtra("case") ?: return@LaunchedEffect
                        navigator.popToRoot()
                        appSettingsRepository.themeScheme.setValue(
                            if (intent.getBooleanExtra("dark", false)) AppThemeScheme.CLASSIC_BLACK else AppThemeScheme.DEFAULT
                        )
                        delay(400.milliseconds)
                        if (authRepository.currentUser() == null) {
                            authRepository.fetchStatus()
                        }
                        delay(200.milliseconds)
                        navigator.navigate(when(direct) {
                            "profile" -> IUserSpaceScreen()
                            "friends" -> IUserSpaceScreen(group = UserSpaceSection.Friends, initialTab = UserSpaceSubPage.Friends)
                            "blogs" -> IUserSpaceScreen(group = UserSpaceSection.Blogs, initialTab = UserSpaceSubPage.MyBlogs)
                            "inbox" -> IMessageCenterScreen()
                            "announcements" -> IMessageCenterScreen(MessageCenterTab.Announcements)
                            "editor" -> IForumEditorScreen(ForumId(2))
                            "post" -> IThreadReaderScreen(ThreadId(3), "原生附件測試")
                            else -> IInAppLinkResolvingScreen("https://bbs.yamibo.com/" + direct.replace('~', '&'))
                        })
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_FROM_NOTIFICATION_SIGN_IN = "extra_from_notification_sign_in"
        const val EXTRA_FROM_MESSAGE_NOTIFICATION = "extra_from_message_notification"
    }
}
