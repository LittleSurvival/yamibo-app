package me.thenano.yamibo.yamibo_app.userspace.blog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.model.BlogClass
import io.github.littlesurvival.dto.value.BlogClassId
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.RestorableNavigatable
import me.thenano.yamibo.yamibo_app.navigation.RestorableScreenEntry
import me.thenano.yamibo.yamibo_app.navigation.TypedRestorableNavigatableDecoder
import me.thenano.yamibo.yamibo_app.navigation.emptyRestoreSnapshot
import me.thenano.yamibo.yamibo_app.userspace.IUserSpaceScreen
import me.thenano.yamibo.yamibo_app.userspace.blog.components.*
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash

@RestorableScreenEntry
class IBlogManagerScreen : RestorableNavigatable {
    override val id = buildId()
    override val restoreDecoder = Decoder
    override fun toRestoreSnapshot() = emptyRestoreSnapshot(Decoder)

    @Composable
    override fun Content() {
        SpacePage(i18n("日誌管理")) {
            val repository = LocalBlogRepository.current
            val navigator = LocalNavigator.current
            var classId by remember { mutableStateOf<BlogClassId?>(null) }
            var page by remember { mutableIntStateOf(1) }
            var reload by remember { mutableIntStateOf(0) }
            var away by remember { mutableStateOf(false) }
            var created by remember { mutableStateOf(false) }
            val active = navigator.currentScreen === this@IBlogManagerScreen
            LaunchedEffect(active) {
                if (active && away) {
                    if (created) {
                        classId = null
                        page = 1
                        created = false
                    }
                    reload++
                }
                away = !active
            }
            SpaceLoad(reload, request = { repository.fetchClasses() }) { response ->
                val selected = response.classes.firstOrNull { it.classId == classId }
                Column(Modifier.fillMaxSize()) {
                    BlogClassActions(
                        classes = response.classes,
                        selected = selected,
                        onSelect = { classId = it; page = 1 },
                        onChange = { classId = it; page = 1; reload++ },
                        onNewBlog = {
                            navigator.navigate(IBlogEditorScreen(initialClass = selected?.classId) { created = true })
                        },
                    )
                    SpaceLoad(classId, page, request = { repository.fetchMyBlogs(selected?.classId, page) }) { data ->
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                            if (data.blogs.isEmpty()) item {
                                YamiboEmptyContent(i18n("沒有找到日誌"), Modifier.padding(24.dp))
                            }
                            items(data.blogs, key = { it.blogId.value }) { blog ->
                                BlogCard(
                                    blog,
                                    onClick = { navigator.navigate(IBlogReaderScreen(blog.blogId, blog.author.uid, blog.title)) },
                                    onUserClick = { navigator.navigate(IUserSpaceScreen(it.uid, it.name)) },
                                )
                            }
                            item { YamiboPageNavigation(data.pagination) { page = it } }
                        }
                    }
                }
            }
        }
    }

    companion object Decoder : TypedRestorableNavigatableDecoder<IBlogManagerScreen>(IBlogManagerScreen::class) {
        override fun decode(payload: String) = IBlogManagerScreen()
    }
}

@Composable
private fun BlogClassActions(
    classes: List<BlogClass>,
    selected: BlogClass?,
    onSelect: (BlogClassId?) -> Unit,
    onChange: (BlogClassId?) -> Unit,
    onNewBlog: () -> Unit,
) {
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SpaceChoice(
            i18n("個人分類"), listOf(null) + classes, selected,
            label = { it?.name ?: i18n("全部日誌") },
        ) { onSelect(it?.classId) }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            YamiboActionChip(i18n("寫日誌"), onNewBlog, selected = true)
            YamiboActionChip(i18n("新增分類"), { adding = true })
            if (selected != null) {
                YamiboActionChip(i18n("重新命名"), { editing = true })
                YamiboActionChip(i18n("刪除分類"), { deleting = true })
            }
        }
    }
    if (adding || editing || deleting) {
        BlogClassDialog(
            current = if (adding) null else selected,
            deleting = deleting,
            onDismiss = { adding = false; editing = false; deleting = false },
            onChange = onChange,
        )
    }
}

@Composable
private fun BlogClassDialog(
    current: BlogClass?,
    deleting: Boolean,
    onDismiss: () -> Unit,
    onChange: (BlogClassId?) -> Unit,
) {
    val repository = LocalBlogRepository.current
    val userSpace = LocalUserSpaceRepository.current
    val auth = LocalAuthRepository.current
    val feedback = LocalAppFeedbackController.current
    val action = rememberSpaceSubmission()
    var name by remember { mutableStateOf(current?.name.orEmpty()) }
    val title = when {
        deleting -> i18n("刪除分類")
        current != null -> i18n("重新命名")
        else -> i18n("新增分類")
    }
    SpaceDialog(
        title, onDismiss, action, confirm = if (deleting) i18n("確認刪除") else i18n("儲存"),
        enabled = deleting || name.isNotBlank() && name.trim() != current?.name &&
            name.trim().count { !it.isLowSurrogate() } <= 40,
        onConfirm = {
            if (deleting && current != null) {
                action.submit(request = {
                    auth.refreshFormHash().flatMapSuccess { repository.deleteClass(current.classId, it) }
                }) {
                    feedback.post(i18n("已將 {} 篇日誌移回未分類", it.unclassifiedCount))
                    userSpace.clearBlogPages()
                    onChange(null)
                }
            } else {
                action.submit(request = {
                    auth.refreshFormHash().flatMapSuccess { repository.saveClass(current?.classId, name.trim(), it) }
                }) {
                    feedback.post(i18n("已儲存分類「{}」", it.className))
                    userSpace.clearBlogPages()
                    onChange(it.classId)
                }
            }
        },
    ) {
        if (deleting) {
            Text(i18n("刪除「{}」後，分類內的日誌會保留並移回未分類。", current?.name.orEmpty()))
        } else {
            SpaceInput(i18n("分類名稱（最多 40 字）"), name, !action.busy) { name = it }
        }
    }
}
