package me.thenano.yamibo.yamibo_app.thread.reader.components.thread

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.query.ThreadQuery
import io.github.littlesurvival.dto.value.PostId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.thread.isReadable
import me.thenano.yamibo.yamibo_app.repository.thread.readerText
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderDialog

@Composable
internal fun ThreadDetailsDialog(
    page: ThreadPage,
    onDismiss: () -> Unit,
    onOpen: (ThreadQuery?, PostId?) -> Unit,
) {
    val threads = LocalThreadRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val thread = page.thread
    val needsOpener = (thread.special != 0 || thread.sortId.value > 0) &&
        (page.special?.loaded == false || page.posts.none { it.isFirst })
    var current by remember { mutableStateOf(page.takeUnless { needsOpener }) }
    var error by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(thread.tid, retry) {
        if (!needsOpener) return@LaunchedEffect
        error = null
        when (val result = threads.fetchThread(ThreadQuery(thread.tid))) {
            is YamiboResult.Success -> current = result.value
            else -> error = i18n(errors.resolve(result))
        }
    }
    ReaderDialog(i18n("主題詳情"), onDismiss, error = error) {
        Text(thread.title, fontWeight = FontWeight.Bold)
        Text(i18n("{} 次瀏覽 · {} 則回覆 · {} 則點評", thread.viewCount, thread.replyCount, thread.commentCount))
        thread.recommends?.let { Text(i18n("推薦分數 {}", it)) }
        thread.recommendAdd?.let { Text(i18n("{} 人推薦", it)) }
        thread.recommendSub?.let { Text(i18n("{} 人反對", it)) }
        thread.replyNotice?.let { Text(if (it) i18n("已開啟回覆提醒") else i18n("已關閉回覆提醒")) }
        thread.threadTypeName.takeIf { it.isNotBlank() }?.let { Text(it.readerText()) }
        val data = current
        when {
            error != null -> YamiboActionChip(i18n("重新載入"), { retry++ })
            data == null -> Text(i18n("正在讀取首帖"))
            data.posts.any { it.isFirst && it.isReadable() } -> SpecialDetails(data, onOpen)
            needsOpener || thread.special != 0 -> Text(i18n("首帖目前無法閱讀。"))
        }
    }
}

@Composable
private fun SpecialDetails(page: ThreadPage, onOpen: (ThreadQuery?, PostId?) -> Unit) {
    val tid = page.thread.tid
    val colors = YamiboTheme.colors
    val special = page.special?.takeUnless { it.loaded == false }
    page.threadSort?.let { classification ->
        Text(classification.name.readerText(), color = colors.brownPrimary, fontWeight = FontWeight.Bold)
        classification.options.forEach { field ->
            val value = field.value.displayText()
            if (value.isNotBlank()) Text("${field.title.readerText()}  $value${field.unit.readerText()}")
        }
    }
    special?.reward?.let { reward ->
        Text(i18n("懸賞 {} 點", reward.price), color = colors.brownPrimary)
        reward.bestPost?.takeIf { it.pid.value > 0 && (it.tid == null || it.tid == tid) }?.let { best ->
            YamiboActionChip(i18n("查看最佳回覆"), { onOpen(ThreadQuery(tid), best.pid) })
        }
    }
    special?.trade?.forEach { trade ->
        if (trade.tid != null && trade.tid != tid) return@forEach
        Text(trade.title?.readerText().orEmpty().ifBlank { i18n("商品") }, color = colors.brownPrimary)
        trade.price?.let { Text(i18n("售價 {}", it)) }
        trade.credit?.let { Text(i18n("所需積分 {}", it)) }
        trade.locus?.let { Text(it.readerText()) }
        trade.expirationDays?.let { Text(if (it < 0) i18n("已到期") else i18n("剩餘 {} 天", it)) }
        trade.pid?.takeIf { it.value > 0 }?.let { pid ->
            YamiboActionChip(i18n("查看商品樓層"), { onOpen(ThreadQuery(tid), pid) })
        }
    }
    special?.activity?.takeIf { it.tid == null || it.tid == tid }?.let { activity ->
        Text(activity.category?.readerText().orEmpty().ifBlank { i18n("活動") }, color = colors.brownPrimary)
        activity.place?.let { Text(i18n("地點 {}", it.readerText())) }
        activity.startTime?.let { Text(i18n("開始時間 {}", it)) }
        activity.endTime?.let { Text(i18n("結束時間 {}", it)) }
        activity.applicationDeadline?.let { Text(i18n("報名截止 {}", it)) }
        activity.cost?.let { Text(i18n("費用 {}", it)) }
        Text(i18n("報名人數 {}", activity.applicationCount))
        activity.participantLimit?.takeIf { it > 0 }?.let { Text(i18n("人數上限 {}", it)) }
        if (activity.applied) Text(i18n("已報名"))
        if (activity.closed) Text(i18n("活動已結束"))
    }
    special?.debate?.takeIf { it.tid == null || it.tid == tid }?.let { debate ->
        Text(i18n("辯論"), color = colors.brownPrimary)
        debate.affirmative?.let { Text(i18n("正方「{}」", it.readerText())) }
        debate.negative?.let { Text(i18n("反方「{}」", it.readerText())) }
        debate.affirmativeVotes?.let { Text(i18n("正方 {} 票", it)) }
        debate.negativeVotes?.let { Text(i18n("反方 {} 票", it)) }
        debate.myStand?.let { Text(when (it) {
            1 -> i18n("我支持正方")
            2 -> i18n("我支持反方")
            else -> i18n("尚未投票")
        }) }
        debate.endTime?.let { Text(i18n("結束時間 {}", it)) }
        debate.umpire?.let { Text(i18n("裁判 {}", it)) }
        debate.umpirePointHtml?.let { Text(it.readerText()) }
        debate.bestDebater?.let { Text(i18n("最佳辯手 {}", it)) }
    }
    special?.plugin?.let { Text(i18n("主題插件 {}", it.identifier)) }
}

private fun JsonElement.displayText(): String = when (this) {
    JsonNull -> ""
    is JsonPrimitive -> content.readerText()
    is JsonArray -> joinToString("、") { it.displayText() }
    is JsonObject -> entries.joinToString("、") { (key, value) -> "${key.readerText()} ${value.displayText()}" }
}
