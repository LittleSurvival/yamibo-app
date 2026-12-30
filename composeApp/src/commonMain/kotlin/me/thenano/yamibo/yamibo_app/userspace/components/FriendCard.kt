package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.page.Friend
import io.github.littlesurvival.dto.page.UserSpaceFriendPage
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n

@Composable
internal fun FriendCard(
    item: Friend,
    page: UserSpaceFriendPage,
    onUserClick: () -> Unit,
    onMessageClick: (() -> Unit)?,
    onChanged: () -> Unit,
) {
    val colors = YamiboTheme.colors
    val blocked = page.type == "blacklist"
    var managing by remember(item) { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onUserClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UserAvatar(item.user.avatarUrl, size = 42)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.user.name.ifBlank { "UID ${item.user.uid.value}" },
                color = colors.textStrong, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
            page.friendGroups?.firstOrNull { it.groupId == item.groupId }?.let {
                Text(it.name, color = colors.brownPrimary, fontSize = 12.sp)
            }
            item.description.takeIf { it.isNotBlank() }?.let {
                Text(it, color = colors.brownPrimary.copy(alpha = 0.65f), fontSize = 12.sp)
            }
        }
        if (onMessageClick != null) {
            SmallActionButton(i18n("發消息"), onMessageClick)
        }
        if (blocked || (page.type == "friend" && item.isFriend)) {
            Spacer(Modifier.width(6.dp))
            SmallActionButton(if (blocked) i18n("解除封鎖") else i18n("管理")) { managing = true }
        }
    }
    if (managing) FriendManagementDialog(item, page, onDismiss = { managing = false }) {
        managing = false
        onChanged()
    }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
}
