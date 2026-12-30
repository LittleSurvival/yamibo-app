package me.thenano.yamibo.yamibo_app.favorite

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ShelfItem
import io.github.littlesurvival.dto.model.ShelfPlacement
import io.github.littlesurvival.dto.page.ShelfPage
import io.github.littlesurvival.dto.payload.ShelfContainerKind
import io.github.littlesurvival.dto.payload.ShelfOperation
import io.github.littlesurvival.dto.value.UserId
import kotlin.time.Clock
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalShelfRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.layout.centeredFeed
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.favorite.components.ShelfContainerEditor
import me.thenano.yamibo.yamibo_app.favorite.components.ShelfImportDialog
import me.thenano.yamibo.yamibo_app.forum.search.ISearchScreen
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.repository.favorite.ShelfRepository
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.thread.detail.novel.INovelThreadDetailScreen
import me.thenano.yamibo.yamibo_app.thread.detail.tag.ITagDetailScreen
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen

internal class IShelfScreen : Navigatable {
    override val id = buildId()

    @Composable
    override fun Content() {
        val revision by UserStore.accountRevisions.collectAsState()
        val navigator = LocalNavigator.current
        val colors = YamiboTheme.colors
        Scaffold(
            topBar = { YamiboTopBar(i18n("雲端書架"), onBack = { navigator.pop() }) },
            containerColor = colors.creamBackground, contentColor = colors.textOnBackground,
        ) { padding ->
            Box(Modifier.padding(padding).centeredFeed().fillMaxHeight()) {
                key(revision) {
                    val uid = LocalAuthRepository.current.currentUser()?.user?.uid
                    if (uid == null) YamiboEmptyContent(i18n("請先登入"), Modifier.fillMaxSize())
                    else ShelfContent(uid)
                }
            }
        }
    }
}

private enum class Panel { Category, Collection, Rename, Import, Card, Remove, RemoveContainer, Reset, Discard }

@Composable
private fun ShelfContent(uid: UserId) {
    val repository = LocalShelfRepository.current
    val scope = rememberCoroutineScope()
    val feedback = LocalAppFeedbackController.current
    val errors = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    var page by remember { mutableStateOf<ShelfPage?>(null) }
    var busy by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf(repository.hasPending(uid)) }
    var failure by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf<String?>(null) }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var selected by remember { mutableStateOf<ShelfItem?>(null) }

    suspend fun message(result: YamiboResult<*>) = when ((result as? YamiboResult.ApiFailure)?.code) {
        "app_favorites_unavailable" -> i18n("本站目前未提供雲端書架。")
        "page_stale", "entity_conflict", "snapshot_required", "revision_conflict", "sequence_gap",
        "sequence_old", "seq_reused" -> i18n("書架已在其他裝置變更，請重新整理後再操作。")
        "limit_exceeded" -> i18n("已達書架限制，請減少項目或縮短名稱。")
        "reset_rate_limited" -> i18n("尚未到可重建書架的時間。")
        "account_mismatch" -> i18n("登入帳號已變更")
        else -> i18n(errors.resolve(result))
    }

    fun run(action: (suspend () -> YamiboResult<*>)? = null, success: (Any?) -> String = { i18n("書架已更新") }) {
        if (busy) return
        busy = true
        failure = null
        scope.launch {
            try {
                if (action != null) {
                    val result = action()
                    pending = repository.hasPending(uid)
                    if (result !is YamiboResult.Success) {
                        failure = message(result)
                        if (pending || result is YamiboResult.ApiFailure && result.statusCode == 409) panel = null
                        return@launch
                    }
                    panel = null
                    feedback.post(success(result.value))
                }
                when (val result = repository.load(uid, page)) {
                    is YamiboResult.Success -> {
                        val updated = result.value
                        page = updated
                        if (updated.categories.none { it.id == filter } && updated.collections.none { it.id == filter }) filter = null
                    }
                    else -> failure = message(result)
                }
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(uid) { run() }
    val data = page
    if (data == null) {
        val error = failure
        if (busy || error == null) YamiboLoadingContent(Modifier.fillMaxSize())
        else YamiboErrorContent(error, { run() }, Modifier.fillMaxSize())
        return
    }
    val category = data.categories.firstOrNull { it.id == filter }
    val collection = data.collections.firstOrNull { it.id == filter }
    val parent = category?.id ?: collection?.parentId ?: ShelfRepository.DEFAULT_ID
    val container = filter ?: ShelfRepository.DEFAULT_ID
    val names = remember(data) { data.containerNames() }
    val entries = remember(data, filter) {
        data.items.filter { filter == null || container in it.placement()?.containerIds.orEmpty() }.sortedByDescending { it.placement()?.favoriteAtMs }
    }
    fun submit(ops: List<ShelfOperation>) = run({ repository.submit(data, ops) })
    fun dismiss() {
        if (!busy) panel = null
    }
    val enabled = !busy && !pending && failure == null
    LazyColumn(
        modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(i18n("只管理這個帳號的雲端書架。加入或移除主題也會更新網站收藏，本機書架保持不變。"))
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                YamiboActionChip(if (busy) i18n("處理中…") else i18n("重新整理"), { run() }, enabled = !busy)
                if (pending) {
                    YamiboActionChip(i18n("重試原操作"), { run({ repository.retry(uid) }) }, enabled = !busy)
                    YamiboActionChip(i18n("捨棄待送紀錄"), { panel = Panel.Discard }, enabled = !busy)
                } else {
                    YamiboActionChip(i18n("從本機加入"), { panel = Panel.Import }, enabled = enabled)
                    YamiboActionChip(i18n("更新卡片"), {
                        run({ repository.refreshCards(data) }) { i18n("已更新 {} 張卡片", it.toString()) }
                    }, enabled = enabled)
                    YamiboActionChip(i18n("重建書架"), { panel = Panel.Reset }, enabled = enabled)
                }
            }
            if (pending) Text(i18n("有一筆變更尚未確認。重試會沿用原始內容。"), color = colors.redAccent)
            if (panel == null) failure?.let { Text(it, color = colors.redAccent) }
        }
        item {
            LazyRow(Modifier.padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { YamiboActionChip(i18n("全部"), { filter = null }, selected = filter == null) }
                items(names.keys.toList()) { id ->
                    YamiboActionChip(names.getValue(id), { filter = id }, selected = id == filter)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                YamiboActionChip(i18n("新增分類"), { panel = Panel.Category },
                    enabled = enabled && data.categories.size < data.limits.maxCategories)
                if (category != null) YamiboActionChip(i18n("新增合集"), { panel = Panel.Collection }, enabled = enabled)
                if (filter != null) {
                    YamiboActionChip(i18n("編輯"), { panel = Panel.Rename }, enabled = enabled)
                    val kind = if (category != null) ShelfContainerKind.Category else ShelfContainerKind.Collection
                    val order = if (category != null) data.categories.map { it.id }
                        else data.collections.filter { it.parentId == parent }.map { it.id }
                    val index = order.indexOf(container)
                    fun move(before: String?) = submit(listOf(ShelfOperation.MoveContainer(container, kind, before)))
                    YamiboActionChip(i18n("前移"), { move(order.getOrNull(index - 1)) }, enabled = enabled && index > 0)
                    YamiboActionChip(i18n("後移"), { move(order.getOrNull(index + 2)) }, enabled = enabled && index in 0 until order.lastIndex)
                    if (container != ShelfRepository.DEFAULT_ID) {
                        YamiboActionChip(i18n("刪除"), { panel = Panel.RemoveContainer }, enabled = enabled)
                    }
                }
            }
        }
        if (entries.isEmpty()) item { YamiboEmptyContent(i18n("尚無收藏")) }
        items(entries, key = { it.id }) { entry ->
            ShelfEntry(entry, names, enabled, { selected = entry; panel = Panel.Card }, { selected = entry; panel = Panel.Remove })
        }
    }
    val item = selected
    val canReset = Clock.System.now().toEpochMilliseconds() >= (data.nextResetAtMs ?: 0)
    when (panel) {
        Panel.Category, Panel.Collection, Panel.Rename -> ShelfContainerEditor(
            data, if (panel == Panel.Rename) container else null, parent,
            panel == Panel.Collection || panel == Panel.Rename && collection != null, busy, failure, { dismiss() }, { submit(it) },
        )
        Panel.Import -> ShelfImportDialog(data, container, busy, failure, { dismiss() }, { submit(it) })
        Panel.Card -> if (item != null) ShelfCardEditor(item, names, busy, failure, { dismiss() }, { submit(it) })
        Panel.Remove -> if (item != null) ShelfConfirm(
            i18n("從雲端書架移除「{}」？", item.displayTitle()), i18n("若是主題的最後一筆收藏，網站收藏也會移除。"),
            busy, failure, { dismiss() },
        ) { submit(listOf(ShelfOperation.DeleteItem(item.id))) }
        Panel.RemoveContainer -> ShelfDeleteContainer(
            name = names[container].orEmpty(), category = category != null, busy = busy, failure = failure,
            onDismiss = { dismiss() },
        ) { moveToDefault ->
            val op = if (category != null) ShelfOperation.DeleteCategory(container, moveToDefault)
                else ShelfOperation.DeleteCollection(container)
            submit(listOf(op))
        }
        Panel.Reset -> ShelfConfirm(
            i18n("從網站收藏重建書架？"),
            if (canReset) i18n("所有雲端分類、合集、搜尋和閱讀方式都會清除，只重新匯入網站收藏的主題。每天限一次。")
            else i18n("尚未到可重建書架的時間。"),
            busy, failure, { dismiss() }, canReset,
        ) { run({ repository.reset(data) }) { i18n("已重新匯入 {} 個主題", it.toString()) } }
        Panel.Discard -> ShelfConfirm(
            i18n("捨棄待送紀錄？"), i18n("已在網站完成的變更不會撤銷。尚未送達的變更將遺失。"),
            busy, failure, { dismiss() },
        ) { run({ repository.discard(uid) }) { i18n("已捨棄待送紀錄") } }
        null -> Unit
    }
}

@Composable
private fun ShelfEntry(item: ShelfItem, names: Map<String, String>, enabled: Boolean, edit: () -> Unit, remove: () -> Unit) {
    val colors = YamiboTheme.colors
    val navigator = LocalNavigator.current
    val title = item.displayTitle()
    val (kind, target) = when (item) {
        is ShelfItem.Thread -> i18n("主題帖") to IThreadReaderScreen(item.tid, title)
        is ShelfItem.Novel -> i18n("小說") to INovelThreadDetailScreen(item.tid, title, item.authorId)
        is ShelfItem.Manga -> i18n("漫畫") to ITagDetailScreen(item.tagId, title)
        is ShelfItem.Search -> i18n("搜尋訂閱") to ISearchScreen(item.scopeFid, item.query)
        is ShelfItem.Deleted -> return
    }
    Surface(
        shape = RoundedCornerShape(14.dp), color = colors.creamSurface, contentColor = colors.textOnSurface,
        onClick = { navigator.navigate(target) },
    ) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val card = (item as? ShelfItem.Thread)?.card ?: (item as? ShelfItem.Novel)?.card
            val labels = buildList {
                add(kind)
                when (card?.serialStatus) {
                    "ongoing" -> add(i18n("連載中"))
                    "completed" -> add(i18n("已完結"))
                }
                if (card?.nativeLinked == true) add(i18n("網站收藏"))
            }
            Text(labels.joinToString(" · "), color = colors.textOnSurface.copy(alpha = 0.8f), fontSize = 13.sp)
            Text(title, fontWeight = FontWeight.SemiBold, color = colors.textStrong)
            Text(item.placement()?.containerIds.orEmpty().mapNotNull { names[it] }.joinToString(" · "))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                YamiboActionChip(i18n("編輯"), edit, enabled = enabled)
                YamiboActionChip(i18n("移除"), remove, enabled = enabled)
            }
        }
    }
}

internal fun ShelfPage.containerNames() = buildMap {
    val children = collections.groupBy { it.parentId }
    for (category in categories) {
        put(category.id, category.name.orEmpty())
        for (group in children[category.id].orEmpty()) {
            put(group.id, "${category.name} / ${group.name}")
        }
    }
}

internal fun ShelfItem.displayTitle() = when (this) {
    is ShelfItem.Thread -> card.name
    is ShelfItem.Novel -> card.name
    is ShelfItem.Manga -> title
    is ShelfItem.Search -> title
    is ShelfItem.Deleted -> ""
}

internal fun ShelfItem.placement(): ShelfPlacement? = when (this) {
    is ShelfItem.Thread -> placement
    is ShelfItem.Novel -> placement
    is ShelfItem.Manga -> placement
    is ShelfItem.Search -> placement
    is ShelfItem.Deleted -> null
}
