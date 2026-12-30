package me.thenano.yamibo.yamibo_app.thread.detail.tag

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.TagIndexPage
import io.github.littlesurvival.dto.page.TagPage
import io.github.littlesurvival.dto.query.TagContentType
import io.github.littlesurvival.dto.query.TagNameQuery
import io.github.littlesurvival.dto.query.TagQuery
import io.github.littlesurvival.dto.value.TagId
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalTagRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.layout.centeredFeed
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.forum.components.ThreadCard
import me.thenano.yamibo.yamibo_app.forum.rememberForumThreadOpener
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.userspace.IUserSpaceScreen
import me.thenano.yamibo.yamibo_app.userspace.blog.IBlogReaderScreen
import me.thenano.yamibo.yamibo_app.userspace.blog.components.BlogCard

internal class ITagBrowseScreen(
    private val tagId: TagId? = null,
    private val name: String? = null,
    private val initialType: TagContentType? = null,
    private val initialPage: Int = 1,
    private val searchHint: String = "",
) : Navigatable {
    override val id = buildId(tagId?.value, name, initialType, initialPage)

    @Composable
    override fun Content() {
        val nav = LocalNavigator.current
        val colors = YamiboTheme.colors
        val revision by UserStore.accountRevisions.collectAsState()
        Scaffold(
            topBar = { YamiboTopBar(name ?: i18n("標籤瀏覽"), onBack = { nav.pop() }) },
            containerColor = colors.creamBackground,
        ) { padding ->
            key(revision) {
                Column(Modifier.padding(padding).centeredFeed().fillMaxHeight()) {
                    if (tagId == null && name == null) TagDirectory(searchHint)
                    else TagResults(tagId, name, initialType, initialPage.coerceAtLeast(1))
                }
            }
        }
    }
}

@Composable
private fun TagDirectory(initial: String) {
    val repo = LocalTagRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val navigator = LocalNavigator.current
    val colors = YamiboTheme.colors
    var text by remember { mutableStateOf(initial) }
    val query = remember(text) { runCatching { TagNameQuery(text) }.getOrNull() }
    var retry by remember { mutableIntStateOf(0) }
    var index by remember(retry) { mutableStateOf<TagIndexPage?>(null) }
    var error by remember(retry) { mutableStateOf<String?>(null) }
    LaunchedEffect(retry) {
        when (val result = repo.fetchIndex()) {
            is YamiboResult.Success -> index = result.value
            else -> error = i18n(errors.resolve(result))
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YamiboTextField(text, { text = it }, i18n("完整標籤名稱"), Modifier.weight(1f), isError = text.isNotBlank() && query == null)
        YamiboActionChip(i18n("搜尋"), {
            if (query != null) navigator.navigate(ITagBrowseScreen(name = query.name))
        }, selected = true, enabled = query != null)
    }
    if (text.isNotBlank() && query == null) {
        Text(i18n("名稱須符合標籤格式且不超過 20 位元組"), Modifier.padding(horizontal = 14.dp), color = colors.redAccent)
    }
    val data = index
    when {
        error != null -> YamiboErrorContent(error.orEmpty(), { retry++ }, Modifier.fillMaxSize())
        data == null -> YamiboLoadingContent(Modifier.fillMaxSize())
        data.tags.isEmpty() -> YamiboEmptyContent(i18n("尚無標籤"))
        else -> LazyColumn(contentPadding = PaddingValues(14.dp)) {
            item { Text(i18n("公開標籤（最多 100 個）"), color = colors.textOnBackground) }
            item {
                FlowRow(
                    modifier = Modifier.padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    data.tags.forEach { tag ->
                        YamiboActionChip(tag.name, { navigator.navigate(ITagBrowseScreen(tag.id)) })
                    }
                }
            }
        }
    }
}

@Composable
private fun TagResults(id: TagId?, name: String?, initialType: TagContentType?, initialPage: Int) {
    val repo = LocalTagRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val nav = LocalNavigator.current
    val opener = rememberForumThreadOpener()
    val colors = YamiboTheme.colors
    var type by remember { mutableStateOf(initialType) }
    var page by remember { mutableIntStateOf(initialPage) }
    var retry by remember { mutableIntStateOf(0) }
    var tag by remember { mutableStateOf(id) }
    var data by remember(page, type, retry) { mutableStateOf<TagPage?>(null) }
    var error by remember(page, type, retry) { mutableStateOf<String?>(null) }
    var count by remember(tag, retry) { mutableStateOf<Int?>(null) }
    var countError by remember(tag, retry) { mutableStateOf<String?>(null) }
    LaunchedEffect(page, type, retry) {
        val knownId = tag
        val result = if (knownId != null) repo.fetchTag(TagQuery(knownId, type, page))
        else {
            val query = runCatching { TagNameQuery(name.orEmpty(), type, page) }.getOrNull()
            if (query == null) {
                error = i18n("名稱須符合標籤格式且不超過 20 位元組")
                return@LaunchedEffect
            }
            repo.fetchTag(query)
        }
        if (result is YamiboResult.Success) {
            tag = result.value.tag.id
            data = result.value
        } else error = i18n(errors.resolve(result))
    }
    LaunchedEffect(tag, retry) {
        val knownId = tag ?: return@LaunchedEffect
        when (val result = repo.fetchCount(knownId)) {
            is YamiboResult.Success -> count = result.value.count
            else -> countError = i18n(errors.resolve(result))
        }
    }
    fun select(next: TagContentType?) {
        type = next
        page = 1
    }
    val current = data
    when {
        error != null -> YamiboErrorContent(error.orEmpty(), { retry++ }, Modifier.fillMaxSize())
        current == null -> YamiboLoadingContent(Modifier.fillMaxSize())
        else -> key(page, type) {
            LazyColumn(contentPadding = PaddingValues(vertical = 12.dp), modifier = Modifier.fillMaxSize()) {
                item {
                    Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(current.tag.name, color = colors.textStrong)
                        count?.let { Text(i18n("共 {} 筆標籤關聯，部分內容可能無法查看", it), color = colors.textOnBackground) }
                        countError?.let { YamiboActionChip(i18n("重新取得統計"), { retry++ }) }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            YamiboActionChip(i18n("總覽"), { select(null) }, selected = type == null)
                            if (current.availableTypes.thread) {
                                YamiboActionChip(i18n("主題帖"), { select(TagContentType.Threads) }, type == TagContentType.Threads)
                                YamiboActionChip(i18n("漫畫目錄"), {
                                    nav.navigate(ITagDetailScreen(current.tag.id, current.tag.name))
                                })
                            }
                            if (current.availableTypes.blog) {
                                YamiboActionChip(i18n("日誌"), { select(TagContentType.Blogs) }, type == TagContentType.Blogs)
                            }
                        }
                    }
                }
                items(current.content.threads) { thread ->
                    ThreadCard(thread,
                        onClick = { opener.open(thread.tid, thread.title, summary = thread) },
                        onAuthorClick = { nav.navigate(IUserSpaceScreen(it.uid, it.name)) })
                }
                items(current.content.blogs) { blog ->
                    BlogCard(blog,
                        onClick = { nav.navigate(IBlogReaderScreen(blog.blogId, blog.author.uid, blog.title)) },
                        onUserClick = { nav.navigate(IUserSpaceScreen(it.uid, it.name)) })
                }
                if (current.content.threads.isEmpty() && current.content.blogs.isEmpty()) {
                    item { YamiboEmptyContent(i18n("目前沒有可查看的內容")) }
                }
                current.pagination?.let { pagination ->
                    item { YamiboPageNavigation(pagination) { page = it } }
                }
            }
        }
    }
}
