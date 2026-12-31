package me.thenano.yamibo.yamibo_app.message.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.page.Announcement
import io.github.littlesurvival.dto.page.AnnouncementSummary
import io.github.littlesurvival.dto.payload.DeleteAnnouncementPayload
import io.github.littlesurvival.dto.payload.DeleteMailboxItemPayload
import io.github.littlesurvival.dto.value.AnnouncementId
import io.github.littlesurvival.dto.value.FormHash
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlRenderer
import me.thenano.yamibo.yamibo_app.userspace.components.AccountActionDialog
import me.thenano.yamibo.yamibo_app.userspace.components.SmallBadge

@Composable
internal fun MailboxDeleteDialog(
    title: String,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit,
    payload: (FormHash) -> DeleteMailboxItemPayload,
) {
    val repository = LocalUserSpaceRepository.current
    AccountActionDialog(
        title = title,
        confirm = i18n("刪除"),
        success = i18n("已從我的信箱刪除"),
        onDismiss = onDismiss,
        onSuccess = onDeleted,
        submit = { repository.deleteMailboxItem(payload(it)) },
    ) {
        Text(i18n("僅從你的信箱刪除，無法復原。"))
    }
}

@Composable
internal fun AnnouncementCard(
    item: AnnouncementSummary,
    onUserClick: (User) -> Unit,
    onChanged: (removed: Boolean) -> Unit,
) {
    val colors = YamiboTheme.colors
    val author = item.author?.takeIf { it.uid.value > 0 }
    val title = author?.name?.takeIf { it.isNotBlank() } ?: i18n("系統消息")
    var open by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().combinedClickable(
            enabled = item.announcementId.value > 0,
            onClick = { open = true },
            onLongClickLabel = i18n("刪除公告"),
            onLongClick = { deleting = true },
        ).padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        UserAvatar(
            author?.avatarUrl, size = 42,
            modifier = if (author != null) Modifier.clickable { onUserClick(author) } else Modifier,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, color = colors.textStrong, fontWeight = FontWeight.SemiBold)
                if (item.isUnread) SmallBadge(i18n("未讀"))
            }
            Text(item.timeCreate.text, color = colors.textDark, fontSize = 12.sp)
            Text(item.preview, color = colors.textOnBackground, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
    if (open || deleting) {
        AnnouncementDialog(
            id = item.announcementId,
            titleHint = title,
            deleteOnly = deleting,
            onDismiss = {
                open = false
                deleting = false
            },
            onChanged = { removed -> if (removed || item.isUnread) onChanged(removed) },
        )
    }
}

@Composable
internal fun AnnouncementDialog(
    id: AnnouncementId,
    titleHint: String? = null,
    deleteOnly: Boolean = false,
    onDismiss: () -> Unit,
    onChanged: (removed: Boolean) -> Unit = {},
) {
    val colors = YamiboTheme.colors
    var deleting by remember(id) { mutableStateOf(deleteOnly) }
    if (!deleteOnly) {
        val repository = LocalUserSpaceRepository.current
        val errors = LocalForumErrorMessageResolver.current
        var retry by remember { mutableIntStateOf(0) }
        var detail by remember { mutableStateOf<Announcement?>(null) }
        var error by remember(retry) { mutableStateOf<String?>(null) }
        // Fetching a detail marks this delivery as read. Never prefetch from the list.
        LaunchedEffect(id, retry) {
            when (val result = repository.fetchAnnouncement(id)) {
                is YamiboResult.Success -> detail = result.value.announcement
                else -> error = i18n(errors.resolve(result))
            }
        }
        fun close() {
            onDismiss()
            if (detail != null) onChanged(false)
        }
        AlertDialog(
            onDismissRequest = ::close,
            containerColor = colors.creamSurface,
            titleContentColor = colors.textStrong,
            textContentColor = colors.textOnSurface,
            title = {
                val author = detail?.author?.takeIf { it.uid.value > 0 }?.name?.takeIf { it.isNotBlank() }
                Text(author ?: titleHint ?: i18n("系統消息"))
            },
            confirmButton = { YamiboActionChip(i18n("關閉"), ::close) },
            dismissButton = {
                if (detail != null) YamiboActionChip(i18n("刪除公告"), { deleting = true })
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val current = detail
                    when {
                        current != null -> {
                            Text(current.timeCreate.text, color = colors.textDark, fontSize = 12.sp)
                            if (current.contentHtml.isBlank()) Text(current.contentText)
                            else HtmlRenderer(html = current.contentHtml, modifier = Modifier.fillMaxWidth())
                        }
                        error != null -> {
                            Text(error.orEmpty(), color = colors.redAccent)
                            YamiboActionChip(i18n("重試"), { retry++ })
                        }
                        else -> YamiboLoadingContent(Modifier.size(44.dp))
                    }
                }
            },
        )
    }
    if (deleting) MailboxDeleteDialog(
        title = i18n("刪除公告"),
        onDismiss = { if (deleteOnly) onDismiss() else deleting = false },
        onDeleted = {
            onDismiss()
            onChanged(true)
        },
        payload = { DeleteAnnouncementPayload(it, id) },
    )
}
