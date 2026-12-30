package me.thenano.yamibo.yamibo_app.message.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.page.Conversation
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.userspace.components.SmallBadge

@Composable
internal fun PrivateMessageCard(
    item: Conversation,
    onUserClick: (() -> Unit)?,
    onAction: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val colors = YamiboTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().combinedClickable(
            enabled = onAction != null,
            onClick = { onAction?.invoke() },
            onLongClickLabel = i18n("刪除整段對話"),
            onLongClick = onDelete,
        ).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(if (onUserClick != null) Modifier.clickable(onClick = onUserClick) else Modifier) {
            UserAvatar(item.target.avatarUrl, size = 42)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.title.ifBlank { if (item.pmType == 2) i18n("群聊") else item.target.name },
                    color = colors.textStrong, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (item.unreadCount > 0) {
                    Spacer(Modifier.width(6.dp))
                    SmallBadge(item.unreadCount.toString())
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(item.lastMessage, color = colors.textDark.copy(alpha = 0.8f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(item.lastUpdate.text, color = colors.textDark.copy(alpha = 0.75f), fontSize = 12.sp)
    }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
}
