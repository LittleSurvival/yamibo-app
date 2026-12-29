package me.thenano.yamibo.yamibo_app.components.layout

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.thenano.yamibo.yamibo_app.LocalAppSettingsRepository
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.MainTab
import me.thenano.yamibo.yamibo_app.components.systembars.SystemBarsEffect
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.theme.ensureContrastOn
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.settings.MainNavigationMode
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.util.state

internal val LocalMainSidebarVisible = compositionLocalOf { false }
private val visibleTabs = MainTab.entries.filterNot { it == MainTab.Message }

private fun MainTab.titleText(): String = when (this) {
    MainTab.Home -> i18n("首頁")
    MainTab.History -> i18n("紀錄")
    MainTab.Updates -> i18n("更新")
    MainTab.Message -> i18n("我的消息")
    MainTab.Favorite -> i18n("收藏")
    MainTab.Profile -> i18n("我的")
}

/** Avoid squeezing a phone or a narrow split-screen window, even with a saved tablet preference. */
internal fun MainNavigationMode.showSidebar(width: Dp, height: Dp): Boolean = when (this) {
    MainNavigationMode.AUTO -> width >= 840.dp && height >= 480.dp
    MainNavigationMode.BOTTOM -> false
    MainNavigationMode.SIDEBAR -> width >= 600.dp
}

/** Leave headers at the window edges, but center one readable column below them. */
internal fun Modifier.centeredFeed() = fillMaxWidth().wrapContentWidth().widthIn(max = 792.dp).fillMaxWidth()

@Composable
internal fun MainScreenLayout(
    currentTab: MainTab,
    hasNewMessage: Boolean,
    onTabSelected: (MainTab) -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = YamiboTheme.colors
    val mode = LocalAppSettingsRepository.current.mainNavigationMode.state()
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(colors.creamBackground)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .navigationBarsPadding(),
    ) {
        val sidebar = mode.showSidebar(maxWidth, maxHeight)
        val sidebarWidth = (maxWidth * 0.1875f).coerceIn(168.dp, 264.dp)
        SystemBarsEffect(
            statusBarColor = if (!sidebar && currentTab == MainTab.Home) colors.brownDeep else colors.creamBackground,
            navigationBarColor = colors.navBarBg,
        )
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().weight(1f)) {
                if (sidebar) {
                    Sidebar(
                        currentTab = currentTab,
                        hasNewMessage = hasNewMessage,
                        onTabSelected = onTabSelected,
                        modifier = Modifier.width(sidebarWidth),
                    )
                }
                // Keep a single content slot so resizing doesn't recreate the selected page or its scroll state.
                CompositionLocalProvider(LocalMainSidebarVisible provides sidebar) {
                    Box(Modifier.weight(1f).fillMaxHeight(), content = content)
                }
            }
            if (!sidebar) BottomBar(currentTab, hasNewMessage, onTabSelected)
        }
    }
}

@Composable
private fun Sidebar(
    currentTab: MainTab,
    hasNewMessage: Boolean,
    onTabSelected: (MainTab) -> Unit,
    modifier: Modifier,
) {
    val colors = YamiboTheme.colors
    val itemHeight = 56.dp
    val selectedBackground = colors.navBarIconSelected.copy(alpha = 0.16f).compositeOver(colors.creamBackground)
    BoxWithConstraints(modifier.fillMaxHeight().statusBarsPadding().padding(horizontal = 12.dp)) {
        val headerHeight = ((maxHeight - itemHeight * visibleTabs.size) / 2).coerceAtLeast(0.dp)
        val accountTopPadding = (maxHeight * 0.045f).coerceIn(12.dp, 48.dp)
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
            Box(
                Modifier.fillMaxWidth().heightIn(min = headerHeight)
                    .padding(top = accountTopPadding, bottom = 12.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                AccountShortcut { onTabSelected(MainTab.Profile) }
            }
            Column(Modifier.selectableGroup()) {
                visibleTabs.forEach { tab ->
                    val selected = tab == currentTab
                    val tint = if (selected) {
                        colors.navBarIconSelected.ensureContrastOn(selectedBackground, 4.5)
                    } else {
                        colors.textDark
                    }
                    val background by animateColorAsState(
                        targetValue = if (selected) selectedBackground else colors.creamBackground,
                        animationSpec = tween(120),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = itemHeight)
                            .clip(RoundedCornerShape(12.dp))
                            .background(background)
                            .selectable(selected = selected, role = Role.Tab) { onTabSelected(tab) }
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TabIcon(tab, tint, hasNewMessage)
                        Text(
                            text = tab.titleText(),
                            color = tint,
                            fontSize = 16.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountShortcut(onClick: () -> Unit) {
    val auth = LocalAuthRepository.current
    val revision by UserStore.accountRevisions.collectAsState()
    val user = remember(auth, revision) { auth.currentUser()?.user }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        UserAvatar(url = user?.avatarUrl, size = 56)
        Text(
            text = user?.name ?: i18n("未登入"),
            color = YamiboTheme.colors.textDark,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BottomBar(currentTab: MainTab, hasNewMessage: Boolean, onTabSelected: (MainTab) -> Unit) {
    val colors = YamiboTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth()
            .height(56.dp)
            .background(colors.navBarBg)
            .padding(horizontal = 16.dp)
            .selectableGroup(),
    ) {
        visibleTabs.forEach { tab ->
            val selected = tab == currentTab
            val tint by animateColorAsState(
                targetValue = if (selected) colors.navBarIconSelected else colors.navBarIconUnselected,
                animationSpec = tween(120),
            )
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight()
                    .selectable(selected = selected, role = Role.Tab) { onTabSelected(tab) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                TabIcon(tab, tint, hasNewMessage)
                Text(text = tab.titleText(), color = tint, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun TabIcon(tab: MainTab, tint: Color, hasNewMessage: Boolean) {
    Box {
        Icon(imageVector = tab.icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        if (tab == MainTab.Profile && hasNewMessage) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 3.dp, y = (-2).dp)
                    .size(8.dp)
                    .background(YamiboTheme.colors.redAccent, CircleShape)
            )
        }
    }
}
