package me.thenano.yamibo.yamibo_app

import YamiboIcons
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.components.layout.MainScreenLayout
import me.thenano.yamibo.yamibo_app.favorite.FavoritePage
import me.thenano.yamibo.yamibo_app.history.ReadHistoryPage
import me.thenano.yamibo.yamibo_app.message.MessageCenterScreen
import me.thenano.yamibo.yamibo_app.message.MessageCenterTab
import me.thenano.yamibo.yamibo_app.navigation.*
import me.thenano.yamibo.yamibo_app.profile.ProfilePage
import me.thenano.yamibo.yamibo_app.updates.UpdatesPage
import me.thenano.yamibo.yamibo_app.components.systembars.SystemBarsScope
import kotlin.time.Duration.Companion.milliseconds

enum class MainTab(val icon: ImageVector) {
    Home(YamiboIcons.Home),
    History(YamiboIcons.History),
    Updates(YamiboIcons.New),
    Message(YamiboIcons.Message),
    Favorite(YamiboIcons.Explore),
    Profile(YamiboIcons.Profile)
}

@Serializable
private data class MainScreenRestorePayload(
    val initialTabName: String = MainTab.Home.name,
)
@RestorableScreenEntry
class IMainScreen(val initialTab: MainTab = MainTab.Home) : RestorableNavigatable {
    override val id = buildId(initialTab.name)
    override val restoreDecoder = Decoder

    override fun toRestoreSnapshot(): RestorableScreenSnapshot = restoreSnapshot(
        decoder = restoreDecoder,
        payload = MainScreenRestorePayload(initialTabName = initialTab.name),
    )

    @Composable
    override fun Content() {
        MainScreen(initialTab)
    }

    companion object Decoder : TypedRestorableNavigatableDecoder<IMainScreen>(IMainScreen::class) {
        override fun decode(payload: String): RestorableNavigatable {
            val data = decodeRestorePayload<MainScreenRestorePayload>(payload)
            return IMainScreen(initialTab = MainTab.valueOf(data.initialTabName))
        }
    }
}

@Composable
fun MainScreen(initialTab: MainTab = MainTab.Home) {
    val navigator = LocalNavigator.current
    val initialVisibleTab = remember(initialTab) {
        if (initialTab == MainTab.Message) MainTab.Profile else initialTab
    }
    var currentTab by rememberSaveable { mutableStateOf(initialVisibleTab) }
    var shouldKeepUpdatesTabAlive by rememberSaveable {
        mutableStateOf(initialVisibleTab == MainTab.Updates)
    }
    var reTapHistoryToken by remember { mutableIntStateOf(0) }
    var hasNewMessage by rememberSaveable { mutableStateOf(false) }
    val tabStateHolder = rememberSaveableStateHolder()
    DisposableEffect(currentTab) {
        val handler = {
            if (navigator.currentScreen is IMainScreen && currentTab != MainTab.Home) {
                currentTab = MainTab.Home
                true
            } else {
                false
            }
        }
        navigator.backHandlers.add(handler)
        onDispose { navigator.backHandlers.remove(handler) }
    }

    LaunchedEffect(Unit) {
        if (!shouldKeepUpdatesTabAlive) {
            delay(1200.milliseconds)
            shouldKeepUpdatesTabAlive = true
        }
    }

    LaunchedEffect(currentTab) {
        if (currentTab == MainTab.Updates) {
            shouldKeepUpdatesTabAlive = true
        }
    }

    val updatesTabAlpha by animateFloatAsState(
        targetValue = if (currentTab == MainTab.Updates) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (currentTab == MainTab.Updates) 130 else 70,
            delayMillis = if (currentTab == MainTab.Updates) 70 else 0,
            easing = if (currentTab == MainTab.Updates) LinearOutSlowInEasing else FastOutLinearInEasing,
        ),
        label = "UpdatesTabFade",
    )

    MainScreenLayout(
        currentTab = currentTab,
        hasNewMessage = hasNewMessage,
        onTabSelected = { tab ->
            if (tab == MainTab.History && currentTab == MainTab.History) {
                reTapHistoryToken++
            }
            currentTab = tab
        },
    ) {
        if (shouldKeepUpdatesTabAlive) {
            tabStateHolder.SaveableStateProvider(MainTab.Updates.name) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = updatesTabAlpha }
                        .zIndex(if (currentTab == MainTab.Updates) 1f else -1f)
                ) {
                    SystemBarsScope(active = currentTab == MainTab.Updates) {
                        UpdatesPage()
                    }
                }
            }
        }
        AnimatedContent(
            targetState = currentTab.takeIf { it != MainTab.Updates },
            transitionSpec = {
                fadeIn(
                    animationSpec = tween(
                        durationMillis = 130,
                        delayMillis = 70,
                        easing = LinearOutSlowInEasing,
                    )
                ) togetherWith fadeOut(
                    animationSpec = tween(
                        durationMillis = 70,
                        delayMillis = 0,
                        easing = FastOutLinearInEasing,
                    )
                )
            },
            label = "MainTabFade",
        ) { tab ->
            if (tab == null) {
                Box(modifier = Modifier.fillMaxSize())
                return@AnimatedContent
            }
            tabStateHolder.SaveableStateProvider(tab.name) {
                SystemBarsScope(active = tab == currentTab) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        when (tab) {
                            MainTab.Home -> HomeScreenContent(
                                onNewMessageStatusChange = { hasNewMessage = it },
                            )
                            MainTab.History -> ReadHistoryPage(reTapHistoryToken)
                            MainTab.Updates -> Unit
                            MainTab.Message -> MessageCenterScreen(
                                initialTab = MessageCenterTab.PrivateMessages,
                                mainTabTopBar = true,
                                onPrivateMessageUnreadChange = { hasNewMessage = it },
                            )
                            MainTab.Favorite -> FavoritePage()
                            MainTab.Profile -> ProfilePage(
                                hasNewMessage = hasNewMessage,
                                onNewMessageStatusChange = { hasNewMessage = it },
                            )
                        }
                    }
                }
            }
        }
    }
}
