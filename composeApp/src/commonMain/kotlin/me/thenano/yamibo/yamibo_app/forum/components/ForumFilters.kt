package me.thenano.yamibo.yamibo_app.forum.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.dto.page.ForumPage
import io.github.littlesurvival.dto.query.ForumFilter
import io.github.littlesurvival.dto.query.ForumQuery
import io.github.littlesurvival.dto.query.ForumSpecialType
import io.github.littlesurvival.dto.query.RewardType
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n

internal fun ForumQuery.withOrderFilter(): ForumQuery = when {
    filter != null && filter != ForumFilter.Order -> this
    order == null -> copy(filter = null)
    else -> copy(filter = ForumFilter.Order)
}

private val ForumFilter.label: String
    get() = when (this) {
        ForumFilter.Digest -> i18n("精華")
        ForumFilter.Recommend -> i18n("推薦")
        ForumFilter.Hot -> i18n("熱門")
        ForumFilter.AllSorts -> i18n("全部分類資訊")
        ForumFilter.Date -> i18n("發帖時間")
        ForumFilter.Author -> i18n("作者")
        ForumFilter.Views -> i18n("瀏覽")
        ForumFilter.Replies -> i18n("回覆")
        ForumFilter.LastPost -> i18n("最新回覆")
        ForumFilter.Heat -> i18n("熱度")
        else -> i18n("篩選")
    }

private val ForumSpecialType.label: String
    get() = when (this) {
        ForumSpecialType.Activity -> i18n("活動")
        ForumSpecialType.Debate -> i18n("辯論")
        ForumSpecialType.Poll -> i18n("投票")
        ForumSpecialType.Reward -> i18n("懸賞")
        ForumSpecialType.Trade -> i18n("交易")
    }

internal fun ForumQuery.filterLabel(page: ForumPage): String {
    val selected = when {
        typeId != null -> page.forum.threadTypes.firstOrNull { it.id == typeId }?.name
        sortId != null -> page.forum.threadSorts.firstOrNull { it.id == sortId }?.name
        rewardType == RewardType.Open -> i18n("未解決懸賞")
        rewardType == RewardType.Resolved -> i18n("已解決懸賞")
        specialType != null -> specialType?.label
        time != null -> time
        sinceSeconds == 86400L -> i18n("近 24 小時")
        sinceSeconds != null -> i18n("近 {} 天", (sinceSeconds ?: 0) / 86400)
        filter != ForumFilter.Order -> filter?.label
        else -> null
    }
    val archive = page.archives.firstOrNull { it.id == archiveId }?.name
    return listOfNotNull(archive, selected).joinToString(" · ").ifBlank { i18n("篩選") }
}

internal fun isForumDate(text: String): Boolean {
    if (text.length != 8 || text.any { it !in '0'..'9' }) return false
    val year = text.take(4).toInt()
    val leap = year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
    val days = when (text.substring(4, 6).toInt()) {
        2 -> if (leap) 29 else 28
        4, 6, 9, 11 -> 30
        in 1..12 -> 31
        else -> 0
    }
    return year > 0 && text.takeLast(2).toInt() in 1..days
}

@Composable
internal fun ForumFiltersDialog(
    page: ForumPage,
    query: ForumQuery,
    onDismiss: () -> Unit,
    onApply: (ForumQuery) -> Unit,
) {
    val colors = YamiboTheme.colors
    val allowed = page.filters.allowedFilters
    var draft by remember(query) { mutableStateOf(query.copy(page = 1)) }
    var date by remember(query) { mutableStateOf(query.time.orEmpty().replace("-", "")) }
    val badDate = date.isNotEmpty() && !isForumDate(date)
    val base = ForumQuery(query.forumId, order = query.order, archiveId = draft.archiveId, compact = draft.compact)
    fun select(next: ForumQuery) {
        date = ""
        draft = next
    }

    @Composable
    fun option(title: String, next: ForumQuery) {
        YamiboActionChip(title, { select(next) }, selected = date.isEmpty() && draft.withOrderFilter() == next.withOrderFilter())
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(i18n("篩選"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FilterGroup(i18n("主題帖")) {
                    option(i18n("全部"), base)
                    for (filter in listOf(ForumFilter.Digest, ForumFilter.Recommend, ForumFilter.Hot,
                        ForumFilter.Author, ForumFilter.Views, ForumFilter.Replies, ForumFilter.LastPost, ForumFilter.Heat)) {
                        val key = when (filter) {
                            ForumFilter.Views -> "view"
                            ForumFilter.Replies -> "reply"
                            else -> filter.name.lowercase()
                        }
                        if (key in allowed) option(filter.label, base.copy(filter = filter))
                    }
                }
                if (page.forum.threadTypes.isNotEmpty() && "typeid" in allowed) {
                    FilterGroup(i18n("分類")) {
                        page.forum.threadTypes.forEach { item ->
                            option(item.name, base.copy(filter = ForumFilter.Type, typeId = item.id))
                        }
                    }
                }
                if (page.forum.threadSorts.isNotEmpty() && "sortid" in allowed) {
                    FilterGroup(i18n("分類資訊")) {
                        if ("sortall" in allowed) option(i18n("全部"), base.copy(filter = ForumFilter.AllSorts))
                        page.forum.threadSorts.forEach { item ->
                            option(item.name, base.copy(filter = ForumFilter.Sort, sortId = item.id))
                        }
                    }
                }
                val special = page.filters.allowedSpecialTypes
                if ("specialtype" in allowed && special.isNotEmpty()) {
                    FilterGroup(i18n("特殊主題")) {
                        ForumSpecialType.entries.filter { it.name.lowercase() in special }.forEach { type ->
                            val next = base.copy(filter = ForumFilter.Special, specialType = type)
                            option(type.label, next)
                            if (type == ForumSpecialType.Reward) {
                                option(i18n("未解決懸賞"), next.copy(rewardType = RewardType.Open))
                                option(i18n("已解決懸賞"), next.copy(rewardType = RewardType.Resolved))
                            }
                        }
                    }
                }
                if ("dateline" in allowed) {
                    FilterGroup(i18n("發帖時間")) {
                        listOf(1, 7, 30, 90, 365).forEach { days ->
                            val label = if (days == 1) i18n("近 24 小時") else i18n("近 {} 天", days)
                            option(label, base.copy(filter = ForumFilter.Date, sinceSeconds = days * 86400L))
                        }
                    }
                    YamiboTextField(
                        date,
                        { value ->
                            if (value.length <= 8 && value.all { it in '0'..'9' }) {
                                date = value
                                draft = if (value.isEmpty()) base else base.copy(filter = ForumFilter.Date, time = value)
                            }
                        },
                        label = i18n("指定日期（YYYYMMDD）"),
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = date.length == 8 && badDate,
                    )
                }
                if (page.forum.archiveEnabled && page.archives.isNotEmpty()) {
                    FilterGroup(i18n("存檔")) {
                        YamiboActionChip(i18n("目前版面"), { draft = draft.copy(archiveId = null) }, draft.archiveId == null)
                        page.archives.filter { it.id > 0 }.forEach { archive ->
                            YamiboActionChip(archive.name, { draft = draft.copy(archiveId = archive.id) },
                                selected = draft.archiveId == archive.id)
                        }
                    }
                }
                YamiboActionChip(
                    i18n("顯示主題摘要"),
                    onClick = { draft = draft.copy(compact = !draft.compact) },
                    selected = !draft.compact,
                )
            }
        },
        confirmButton = {
            YamiboActionChip(i18n("套用"), { onApply(draft.withOrderFilter()) }, selected = true, enabled = !badDate)
        },
        dismissButton = { YamiboActionChip(i18n("取消"), onDismiss) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textDark,
    )
}

@Composable
private fun FilterGroup(title: String, content: @Composable () -> Unit) {
    Text(title, color = YamiboTheme.colors.textStrong, fontWeight = FontWeight.SemiBold)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { content() }
}
