package me.thenano.yamibo.yamibo_app.favorite

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.model.FavoriteType
import io.github.littlesurvival.dto.page.FavoritePage
import io.github.littlesurvival.dto.value.ArticleId
import io.github.littlesurvival.dto.value.FavoriteId
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalWebsiteFavoriteRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.layout.centeredFeed
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.forum.IForumScreen
import me.thenano.yamibo.yamibo_app.forum.rememberForumThreadOpener
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.IInAppLinkResolvingScreen
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.userspace.blog.IBlogReaderScreen
import me.thenano.yamibo.yamibo_app.webview.IPlatformWebView

internal class IWebsiteFavoritesScreen(private val type: FavoriteType = FavoriteType.Thread) : Navigatable {
    override val id = buildId(type)

    @Composable
    override fun Content() {
        val revision by UserStore.accountRevisions.collectAsState()
        key(revision) { WebsiteFavoritesScreen(type) }
    }
}

private val FavoriteType.title: String
    get() = when (this) {
        FavoriteType.Thread -> i18n("主題帖")
        FavoriteType.Forum -> i18n("版塊")
        FavoriteType.Group -> i18n("群組")
        FavoriteType.Blog -> i18n("日誌")
        FavoriteType.Album -> i18n("相簿")
    }

@Composable
private fun WebsiteFavoritesScreen(initial: FavoriteType) {
    val colors = YamiboTheme.colors
    val navigator = LocalNavigator.current
    val remote = LocalWebsiteFavoriteRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val uid = LocalAuthRepository.current.currentUser()?.user?.uid
    val opener = rememberForumThreadOpener()
    var type by remember { mutableStateOf<FavoriteType?>(initial) }
    var page by remember { mutableIntStateOf(1) }
    var refresh by remember { mutableIntStateOf(0) }
    var listing by remember(type, page, refresh) { mutableStateOf<FavoritePage?>(null) }
    var error by remember(type, page, refresh) { mutableStateOf<String?>(null) }
    val articles = remember(uid, refresh) { uid?.let(remote::articleIds).orEmpty() }
    fun reload(removing: Boolean = false) {
        if (removing && listing?.items?.size == 1 && page > 1) page--
        refresh++
    }
    LaunchedEffect(type, page, refresh) {
        val filter = type ?: return@LaunchedEffect
        if (uid == null) return@LaunchedEffect
        when (val result = remote.fetchFavorites(uid, filter, page)) {
            is YamiboResult.Success -> listing = result.value
            else -> error = i18n(errors.resolve(result))
        }
    }
    Scaffold(
        topBar = { YamiboTopBar(i18n("網站收藏"), onBack = { navigator.pop() }) },
        containerColor = colors.creamBackground,
    ) { padding ->
        Column(Modifier.padding(padding).centeredFeed().fillMaxHeight()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            ) {
                items(FavoriteType.entries + listOf<FavoriteType?>(null)) { filter ->
                    YamiboActionChip(filter?.title ?: i18n("文章"), {
                        page = 1
                        type = filter
                    }, selected = type == filter)
                }
            }
            val data = listing
            val failure = error
            when {
                uid == null -> YamiboEmptyContent(i18n("請先登入"), Modifier.fillMaxSize())
                type == null -> ArticleFavorites(articles) { reload() }
                failure != null -> YamiboErrorContent(failure, { reload() }, Modifier.fillMaxSize())
                data == null -> YamiboLoadingContent(Modifier.fillMaxSize())
                else -> key(type, page) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                YamiboActionChip(i18n("重新整理"), { reload() })
                            }
                        }
                        if (data.items.isEmpty()) item { YamiboEmptyContent(i18n("尚無收藏")) }
                        items(data.items, key = { it.favoriteId.value }) { entry ->
                            val target = entry.target
                            WebsiteFavoriteRow(
                                title = entry.name.ifBlank { i18n("收藏 #{}", entry.favoriteId.value) },
                                description = entry.description,
                                target = target,
                                id = entry.favoriteId,
                                onChanged = ::reload,
                                onOpen = {
                                    when (target) {
                                        is FavoriteTarget.Thread -> opener.open(target.id, entry.name)
                                        is FavoriteTarget.Forum -> navigator.navigate(IForumScreen(target.id, entry.name))
                                        is FavoriteTarget.Group -> navigator.navigate(IForumScreen(target.id, entry.name))
                                        is FavoriteTarget.Blog -> navigator.navigate(IBlogReaderScreen(target.id, titleHint = entry.name))
                                        is FavoriteTarget.Album -> if (entry.url.isNotBlank()) {
                                            navigator.navigate(IInAppLinkResolvingScreen(normalizeYamiboUrl(entry.url)))
                                        }
                                        else -> if (entry.url.isNotBlank()) {
                                            navigator.navigate(IPlatformWebView(normalizeYamiboUrl(entry.url), entry.name))
                                        }
                                    }
                                },
                            )
                        }
                        item { YamiboPageNavigation(data.pagination) { page = it } }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArticleFavorites(ids: Map<Int, Int>, onChanged: () -> Unit) {
    val navigator = LocalNavigator.current
    var number by remember { mutableStateOf("") }
    var add by remember { mutableStateOf(false) }
    val article = number.toIntOrNull()?.takeIf { it > 0 }
    LazyColumn(
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { Text(i18n("網站未提供文章清單。這裡只列出此帳號在本機收藏的文章。"), color = YamiboTheme.colors.textOnBackground) }
        item {
            YamiboTextField(number, { number = it.filter(Char::isDigit).take(10) }, i18n("文章編號"),
                Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        item { YamiboActionChip(i18n("管理文章收藏"), { add = true }, enabled = article != null) }
        items(ids.entries.sortedByDescending { it.value }, key = { it.key }) { (aid, favid) ->
            val label = i18n("文章 #{}", aid)
            WebsiteFavoriteRow(
                label, null, FavoriteTarget.Article(ArticleId(aid)), FavoriteId(favid), { onChanged() },
                onOpen = { navigator.navigate(IPlatformWebView(normalizeYamiboUrl("portal.php?mod=view&aid=$aid"), label)) },
            )
        }
    }
    if (add && article != null) WebsiteFavoriteDialog(
        FavoriteTarget.Article(ArticleId(article)), title = i18n("文章 #{}", article),
        onChanged = onChanged, onDismiss = { add = false },
    )
}

@Composable
private fun WebsiteFavoriteRow(
    title: String,
    description: String?,
    target: FavoriteTarget,
    id: FavoriteId,
    onChanged: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val colors = YamiboTheme.colors
    var remove by remember { mutableStateOf<Boolean?>(null) }
    Surface(
        modifier = Modifier.fillMaxWidth(), onClick = onOpen,
        color = colors.creamSurface, contentColor = colors.textOnSurface,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, color = colors.textStrong)
            if (!description.isNullOrBlank()) Text(description)
            if (target is FavoriteTarget.Writable) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    YamiboActionChip(i18n("修改收藏說明"), { remove = false })
                    YamiboActionChip(i18n("取消網站收藏"), { remove = true })
                }
            }
        }
    }
    if (remove != null && target is FavoriteTarget.Writable) WebsiteFavoriteDialog(
        target = target, favoriteId = id, description = description, title = title, remove = remove == true,
        onChanged = { onChanged(remove == true) }, onDismiss = { remove = null },
    )
}
