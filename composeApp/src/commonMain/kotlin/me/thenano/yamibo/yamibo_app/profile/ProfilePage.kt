package me.thenano.yamibo.yamibo_app.profile

import YamiboIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.*
import me.thenano.yamibo.yamibo_app.components.layout.centeredFeed
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme.colors
import me.thenano.yamibo.yamibo_app.event.AppEvent
import me.thenano.yamibo.yamibo_app.event.AppEventBus
import me.thenano.yamibo.yamibo_app.event.events.LoginSuccessEvent
import me.thenano.yamibo.yamibo_app.event.events.SignStatusChangedEvent
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.message.IMessageCenterScreen
import me.thenano.yamibo.yamibo_app.message.MessageCenterTab
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.profile.about.IAboutScreen
import me.thenano.yamibo.yamibo_app.profile.download.IDownloadQueueScreen
import me.thenano.yamibo.yamibo_app.profile.settings.ISettingsScreen
import me.thenano.yamibo.yamibo_app.profile.settings.backup.IBackupSettingsScreen
import me.thenano.yamibo.yamibo_app.profile.settings.cloud.IAppSyncSettingsScreen
import me.thenano.yamibo.yamibo_app.profile.settings.components.settingsItemLabel
import me.thenano.yamibo.yamibo_app.profile.sign.ISignWebView
import me.thenano.yamibo.yamibo_app.profile.support.ISupportAppDevelopmentScreen
import me.thenano.yamibo.yamibo_app.repository.SignRepository
import me.thenano.yamibo.yamibo_app.repository.appsync.AppSyncService
import me.thenano.yamibo.yamibo_app.repository.download.DownloadQueueEntry
import me.thenano.yamibo.yamibo_app.repository.download.DownloadStatus
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

internal fun shouldShowDownloadBadge(queue: List<DownloadQueueEntry>): Boolean =
    queue.any { entry -> entry.status == DownloadStatus.Queued || entry.status == DownloadStatus.Downloading }

internal enum class PassiveSignButtonState {
    Signed,
    Available,
}

internal fun resolvePassiveSignButtonState(signRepository: SignRepository): PassiveSignButtonState =
    if (signRepository.getKnownSignedToday() == true) {
        PassiveSignButtonState.Signed
    } else {
        PassiveSignButtonState.Available
    }

internal fun isProfileSignRefreshEvent(event: AppEvent): Boolean =
    event == LoginSuccessEvent || event == SignStatusChangedEvent

private fun PassiveSignButtonState.label(): String = when (this) {
    PassiveSignButtonState.Signed -> i18n("今日已簽到")
    PassiveSignButtonState.Available -> i18n("點擊簽到")
}

@Composable
fun ProfilePage(
    hasNewMessage: Boolean = false,
    onNewMessageStatusChange: (Boolean) -> Unit = {},
) {
    val authRepository = LocalAuthRepository.current
    val feedback = LocalAppFeedbackController.current
    val errors = LocalForumErrorMessageResolver.current
    val downloadRepository = LocalDownloadRepository.current
    val signRepository = LocalSignRepository.current
    val navigator = LocalNavigator.current
    val coroutineScope = rememberCoroutineScope()
    val colors = colors
    val hasDownloadBadge by remember(downloadRepository) {
        downloadRepository.queue
            .map(::shouldShowDownloadBadge)
            .distinctUntilChanged()
    }.collectAsState(false)

    val accountRevision by UserStore.accountRevisions.collectAsState()
    var userInfo by remember(accountRevision) { mutableStateOf(authRepository.currentUser()) }
    var isLoading by remember { mutableStateOf(false) }
    var signRefreshKey by remember { mutableIntStateOf(0) }
    var signButtonTitle by remember {
        mutableStateOf(
            if (userInfo == null) {
                i18n("點擊簽到")
            } else {
                resolvePassiveSignButtonState(signRepository).label()
            }
        )
    }

    fun refreshSignStatus() {
        if (userInfo == null) {
            signButtonTitle = i18n("點擊簽到")
            return
        }
        signButtonTitle = resolvePassiveSignButtonState(signRepository).label()
    }

    LaunchedEffect(Unit) {
        AppEventBus.events.collect { event ->
            if (isProfileSignRefreshEvent(event)) {
                if (event == LoginSuccessEvent) {
                    userInfo = authRepository.currentUser()
                }
                signRefreshKey += 1
            }
        }
    }

    LaunchedEffect(userInfo, signRefreshKey) {
        refreshSignStatus()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.creamBackground)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .centeredFeed()
                .statusBarsPadding()
                .verticalScroll(rememberScrollState())
        ) {
            UserProfileCard(
                userInfo = userInfo,
                isLoading = isLoading,
                onRefresh = {
                    coroutineScope.launch {
                        isLoading = true
                        try {
                            val status = authRepository.fetchStatus()
                            userInfo = authRepository.currentUser()
                            signRefreshKey += 1
                            if (status !is YamiboResult.Success) feedback.post(errors.resolve(status))
                        } finally {
                            isLoading = false
                        }
                    }
                },
                onLogout = {
                    coroutineScope.launch {
                        isLoading = true
                        authRepository.logOut()
                        userInfo = authRepository.currentUser()
                        signRefreshKey += 1
                        isLoading = false
                    }
                },
                modifier = Modifier.padding(top = 12.dp)
            )
            Spacer(Modifier.height(8.dp))

            EntryCard(
                title = signButtonTitle,
                icon = YamiboIcons.EditOrSign,
                enabled = userInfo != null,
                onClick = { navigator.navigate(ISignWebView()) },
            )

            EntryCard(
                title = i18n("我的消息"),
                icon = YamiboIcons.Message,
                showBadge = hasNewMessage,
                onClick = {
                    navigator.navigate(
                        IMessageCenterScreen(
                            initialTab = MessageCenterTab.PrivateMessages,
                            onPrivateMessageUnreadChange = onNewMessageStatusChange,
                        )
                    )
                },
            )

            EntryDivider()

            EntryCard(
                title = i18n("設定"),
                icon = YamiboIcons.Setting,
                onClick = { navigator.navigate(ISettingsScreen()) }
            )

            EntryCard(
                title = i18n("閱讀統計"),
                icon = YamiboIcons.Statistics,
                onClick = { navigator.navigate(IProfileStatisticsScreen()) }
            )

            EntryCard(
                title = i18n("雲端功能"),
                icon = YamiboIcons.CloudSync,
                titleStatus = if (AppSyncService.MODULE_ENABLED) null else i18n("暫不可用"),
                enabled = AppSyncService.MODULE_ENABLED,
                onClick = { navigator.navigate(IAppSyncSettingsScreen()) }
            )

            EntryCard(
                title = i18n("本地資料備份"),
                icon = YamiboIcons.Backup,
                onClick = { navigator.navigate(IBackupSettingsScreen()) }
            )

            EntryCard(
                title = i18n("下載管理"),
                icon = YamiboIcons.Download,
                showBadge = hasDownloadBadge,
                onClick = { navigator.navigate(IDownloadQueueScreen()) }
            )

            EntryDivider()

            EntryCard(
                title = i18n("支持App開發"),
                icon = YamiboIcons.Heart,
                onClick = { navigator.navigate(ISupportAppDevelopmentScreen()) }
            )

            EntryCard(
                title = i18n("關於 ({})", AppVersion.displayName),
                icon = YamiboIcons.InfoCircle,
                onClick = { navigator.navigate(IAboutScreen()) }
            )

            Spacer(Modifier.height(16.dp))
            Text(
                text = i18n("app dev by thenano"),
                color = colors.textDark.copy(alpha = 0.58f),
                fontSize = 13.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
        }

    }
}

@Composable
private fun EntryDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        color = colors.brownLight.copy(alpha = 0.22f),
    )
}

@Composable
private fun EntryCard(
    title: String,
    icon: ImageVector,
    titleStatus: String? = null,
    showBadge: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit = {},
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .profilePressScaleClickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(2.dp),
        colors = CardDefaults.cardColors(containerColor = colors.creamSurface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.size(24.dp)) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = if (enabled) colors.brownPrimary else colors.textDark.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxSize(),
                )
                if (showBadge) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 3.dp, y = (-3).dp)
                            .size(8.dp)
                            .background(colors.redAccent, CircleShape),
                    )
                }
            }
            Spacer(Modifier.size(16.dp))
            Text(
                text = settingsItemLabel(title, titleStatus),
                modifier = Modifier.weight(1f),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) colors.textDark else colors.textDark.copy(alpha = 0.65f),
            )
        }
    }
}
