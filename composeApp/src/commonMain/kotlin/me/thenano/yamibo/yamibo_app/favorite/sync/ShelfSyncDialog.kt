package me.thenano.yamibo.yamibo_app.favorite.sync

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.theme.ensureContrastOn
import me.thenano.yamibo.yamibo_app.favorite.FavoriteDialogButton
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.util.time.currentTimeMillis

@Composable
internal fun ShelfNotice() {
    val shelf = LocalShelfSync.current
    if (shelf.uid == null) return
    var show by remember(shelf) { mutableStateOf(false) }
    if (show) ShelfSyncDialog(shelf, notice = true) { show = false }
    val message = when {
        shelf.failure != null -> shelf.failure
        shelf.status.errors.isNotEmpty() -> i18n("部分收藏無法同步，點此查看")
        shelf.status.conflicts.isNotEmpty() -> i18n("書櫃有待確認的變更")
        else -> null
    } ?: return
    val colors = YamiboTheme.colors
    Surface(
        onClick = { show = true },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(12.dp),
        color = colors.creamSurface,
        contentColor = colors.textStrong,
    ) {
        Text(message, modifier = Modifier.padding(12.dp), fontSize = 13.sp, maxLines = 2)
    }
}

@Composable
internal fun ShelfSyncDialog(shelf: ShelfSyncController, notice: Boolean = false, onDismiss: () -> Unit) {
    val colors = YamiboTheme.colors
    val warning = colors.redAccent.ensureContrastOn(colors.creamSurface, 4.5)
    DisposableEffect(shelf) { onDispose { shelf.dismiss() } }
    val action = shelf.manual
    val status = shelf.status
    val menu = !notice && action == null && !shelf.busy
    val conflict = status.conflicts.isNotEmpty()
    val preview = action == ShelfAction.PreviewReset
    val cooldown = status.nextResetAt > currentTimeMillis()
    val retry = when (action) {
        ShelfAction.Metadata -> ShelfAction.Metadata
        ShelfAction.Reset, ShelfAction.PreviewReset -> ShelfAction.PreviewReset
        else -> ShelfAction.Refresh
    }
    val primary = when {
        menu || shelf.uid == null || shelf.busy -> null
        shelf.failure != null -> i18n("重試") to retry
        status.errors.isNotEmpty() -> if (status.importing) i18n("重試") to retry else null
        conflict -> i18n("保留本機變更") to ShelfAction.KeepLocal
        status.pending > 0 -> i18n("重試") to retry
        preview && !cooldown && status.revision != null -> i18n("確認初始化") to ShelfAction.Reset
        status.skipped > 0 -> i18n("重試") to ShelfAction.Metadata
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textDark,
        title = {
            val title = when {
                menu -> i18n("刷新")
                conflict -> i18n("書櫃有待確認的變更")
                action == ShelfAction.Metadata -> i18n("刷新全部收藏")
                preview || action == ShelfAction.Reset -> i18n("初始化收藏")
                else -> i18n("刷新書櫃")
            }
            Text(title, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (shelf.uid == null) {
                    Text(i18n("登入後會自動同步書櫃與網站收藏。"))
                    return@Column
                }
                when {
                    menu -> {
                        ShelfOption(i18n("刷新書櫃"), i18n("立即同步其他裝置與網站的變更")) {
                            shelf.perform(ShelfAction.Refresh)
                        }
                        ShelfOption(i18n("刷新全部收藏"), i18n("更新收藏帖的標題、封面與連載狀態")) {
                            shelf.perform(ShelfAction.Metadata)
                        }
                        ShelfOption(i18n("初始化收藏"), i18n("依網站收藏重建書櫃，全部放入「預設」")) {
                            shelf.perform(ShelfAction.PreviewReset)
                        }
                    }
                    shelf.busy -> {
                        Text(when (action) {
                            ShelfAction.Metadata -> i18n("已檢查 {} 篇收藏帖", shelf.checked)
                            ShelfAction.Reset -> i18n("正在初始化收藏")
                            else -> i18n("同步中")
                        })
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.brownPrimary,
                            trackColor = colors.brownPrimary.copy(alpha = 0.15f),
                        )
                    }
                    shelf.failure != null -> Text(shelf.failure.orEmpty(), color = warning)
                    status.errors.isNotEmpty() -> status.errors.forEach { Text(it, color = warning) }
                    conflict -> {
                        Text(i18n("以下項目在兩端都有變更。選擇會套用到所有衝突項目，已刪除的項目不會復原。"))
                        status.conflicts.forEach { Text(it, fontWeight = FontWeight.SemiBold) }
                        FavoriteDialogButton(i18n("使用遠端變更"), colors.creamBackground, colors.textStrong) {
                            shelf.perform(ShelfAction.UseRemote)
                        }
                    }
                    status.pending > 0 -> Text(i18n("本機還有變更等待同步。"))
                    preview && cooldown -> Text(i18n("每 24 小時只能初始化一次，請稍後再試"))
                    preview -> {
                        Text(shelf.site, fontSize = 13.sp)
                        Text("${shelf.username} · UID ${shelf.uid}", fontWeight = FontWeight.SemiBold)
                        Text(i18n("網站目前的 {} 篇收藏帖會放入「預設」。標籤和 RSS 也會移到「預設」。", status.websiteCount))
                        Text(i18n("所有裝置的 {} 個自訂類別、{} 個集合、作者版本及自訂封面都會移除。", status.categoryCount, status.collectionCount), color = warning)
                        if (status.unlinkedCount > 0) {
                            Text(i18n("另有 {} 筆未加入網站收藏的舊帖子也會移除。", status.unlinkedCount), color = warning)
                        }
                        Text(i18n("無法復原，每 24 小時只能初始化一次。"))
                    }
                    action == ShelfAction.Metadata -> {
                        Text(i18n("已檢查 {} 篇收藏帖，更新 {} 篇。", status.checked, status.updated))
                        if (status.skipped > 0) Text(i18n("無法讀取 {} 篇，已保留原資料。", status.skipped), color = warning)
                    }
                    action == ShelfAction.Reset -> Text(i18n("收藏已初始化，所有項目都已放入「預設」。"))
                    else -> Text(i18n("同步完成"))
                }
            }
        },
        confirmButton = {
            if (primary != null) {
                FavoriteDialogButton(primary.first, colors.brownDeep, colors.textOnDeep) { shelf.perform(primary.second) }
            }
        },
        dismissButton = {
            FavoriteDialogButton(
                if (preview && !shelf.busy) i18n("取消") else i18n("關閉"),
                colors.brownPrimary.copy(alpha = 0.1f),
                colors.textStrong,
                onDismiss,
            )
        },
    )
}

@Composable
private fun ShelfOption(title: String, description: String, onClick: () -> Unit) {
    val colors = YamiboTheme.colors
    Surface(
        onClick = onClick,
        color = colors.creamBackground,
        contentColor = colors.textStrong,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            Text(description, fontSize = 13.sp, lineHeight = 18.sp, color = colors.textDark)
        }
    }
}
