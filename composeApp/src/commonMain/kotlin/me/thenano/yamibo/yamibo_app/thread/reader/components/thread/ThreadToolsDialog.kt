package me.thenano.yamibo.yamibo_app.thread.reader.components.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.query.ContentPage
import io.github.littlesurvival.dto.query.DebateStand
import io.github.littlesurvival.dto.query.ThreadOrder
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.favorite.WebsiteFavoriteButton
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderDialog

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ThreadToolsDialog(
    page: ThreadPage,
    query: ThreadQuery?,
    author: UserId?,
    onDismiss: () -> Unit,
    onOpen: (ThreadQuery?, PostId?) -> Unit,
    onTagsChanged: () -> Unit,
) {
    val tid = page.thread.tid
    var details by remember { mutableStateOf(false) }
    var tags by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    var single by remember { mutableStateOf(query?.postId != null) }
    var pid by remember { mutableStateOf(query?.postId?.value?.toString().orEmpty()) }
    var uid by remember { mutableStateOf(author?.value?.toString().orEmpty()) }
    var archive by remember { mutableStateOf(query?.archiveId?.toString().orEmpty()) }
    var order by remember {
        mutableStateOf(query?.orderType ?: if (query?.reverse == true) ThreadOrder.Descending else ThreadOrder.Ascending)
    }
    var stand by remember { mutableStateOf(query?.stand) }
    var rush by remember { mutableStateOf(query?.checkRush) }
    var content by remember { mutableStateOf(if (query == null) ContentPage.All else query.contentPage) }
    var part by remember { mutableStateOf((content as? ContentPage.Part)?.number?.toString().orEmpty()) }
    val valid = (uid.isBlank() || (uid.toIntOrNull() ?: 0) > 0) &&
        (!search && !single || (pid.toIntOrNull() ?: 0) > 0) &&
        (search || ((archive.isBlank() || (archive.toIntOrNull() ?: -1) >= 0) &&
            (content !is ContentPage.Part || (part.toIntOrNull() ?: -1) >= 0)))
    if (tags) {
        ThreadTagsDialog(page, onDismiss = { tags = false }, onChanged = onTagsChanged)
        return
    }
    if (details) {
        ThreadDetailsDialog(page, onDismiss = { details = false }, onOpen = onOpen)
        return
    }
    val submit = afterKeyboardDismiss {
        if (!valid) return@afterKeyboardDismiss
        val authorId = uid.toIntOrNull()?.let(::UserId)
        val postId = pid.toIntOrNull()?.let(::PostId)
        if (search) {
            // findpost has its own pagination and only accepts author and direction filters.
            onOpen(ThreadQuery(tid, authorId = authorId, reverse = order == ThreadOrder.Descending), postId)
        } else {
            onOpen(
                ThreadQuery(
                    tid, authorId = authorId, postId = postId.takeIf { single },
                    orderType = order, stand = stand, archiveId = archive.toIntOrNull(), checkRush = rush,
                    contentPage = if (content is ContentPage.Part) ContentPage.Part(part.toInt()) else content,
                ),
                null,
            )
        }
    }
    ReaderDialog(
        title = i18n("主題工具"),
        onDismiss = onDismiss,
        confirm = {
            YamiboPrimaryButton(if (search) i18n("查找") else i18n("套用"), "", valid, false, submit)
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            YamiboActionChip(i18n("主題詳情"), { details = true })
            WebsiteFavoriteButton(FavoriteTarget.Thread(tid))
            if (page.viewer.isLoggedIn) YamiboActionChip(i18n("管理標籤"), { tags = true })
            if (query != null) YamiboActionChip(i18n("回到一般閱讀"), { onOpen(null, null) })
        }
        Choices(i18n("閱讀方式"), listOf(i18n("完整主題"), i18n("查找樓層"), i18n("單一樓層")),
            when { search -> 1; single -> 2; else -> 0 },
        ) { index ->
            search = index == 1
            single = index == 2
            if (search && order != ThreadOrder.Descending) order = ThreadOrder.Ascending
        }
        if (search || single) {
            NumericField(pid, { pid = it }, i18n("帖子編號（PID）"), min = 1, required = true)
        }
        val orders = if (search) listOf(ThreadOrder.Ascending, ThreadOrder.Descending) else ThreadOrder.entries
        Choices(i18n("排序"), orders.map {
            when (it) {
                ThreadOrder.Inherit -> i18n("依網站設定")
                ThreadOrder.Ascending -> i18n("正序")
                ThreadOrder.Descending -> i18n("倒序")
                ThreadOrder.NativeAscending -> i18n("原生正序")
            }
        }, orders.indexOf(order)) { order = orders[it] }
        NumericField(uid, { uid = it }, i18n("只看指定作者（UID，選填）"), min = 1)
        if (!search) {
            val parts = listOf(i18n("依網站設定"), i18n("全文"), i18n("指定分段"))
            Choices(i18n("長文顯示"), parts, when (content) {
                null -> 0
                ContentPage.All -> 1
                is ContentPage.Part -> 2
            }) { index ->
                content = when (index) {
                    0 -> null
                    1 -> ContentPage.All
                    else -> ContentPage.Part(0)
                }
            }
            if (content is ContentPage.Part) {
                NumericField(part, { part = it }, i18n("分段編號"), required = true)
            }
            if (page.thread.special == 5 || page.special?.type == "debate" || stand != null) {
                Choices(i18n("辯論立場"), listOf(i18n("全部"), i18n("中立"), i18n("正方"), i18n("反方")),
                    stand?.let { it.ordinal + 1 } ?: 0,
                ) { stand = DebateStand.entries.getOrNull(it - 1) }
            }
            Choices(i18n("搶樓檢查"), listOf(i18n("依網站設定"), i18n("開啟"), i18n("關閉")),
                when (rush) { null -> 0; true -> 1; false -> 2 },
            ) { rush = if (it == 0) null else it == 1 }
            NumericField(archive, { archive = it }, i18n("存檔編號（選填）"))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(label: String, items: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Text(label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEachIndexed { index, text -> YamiboActionChip(text, { onSelect(index) }, selected = selected == index) }
    }
}

@Composable
private fun NumericField(
    text: String,
    onChange: (String) -> Unit,
    label: String,
    min: Int = 0,
    required: Boolean = false,
) {
    YamiboTextField(
        text, { input -> if (input.all { it in '0'..'9' }) onChange(input) }, label,
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        isError = (required || text.isNotEmpty()) && (text.toIntOrNull() ?: -1) < min,
    )
}
