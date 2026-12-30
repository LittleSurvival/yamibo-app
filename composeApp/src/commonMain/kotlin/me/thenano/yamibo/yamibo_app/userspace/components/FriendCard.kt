package me.thenano.yamibo.yamibo_app.userspace.components

import me.thenano.yamibo.yamibo_app.i18n.i18n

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.thenano.yamibo.yamibo_app.model.page.UserSpaceFriendItem
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme

@Composable
internal fun FriendCard(
    item: UserSpaceFriendItem,
    onUserClick: () -> Unit,
    onMessageClick: (() -> Unit)?,
) {
    val colors = YamiboTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onUserClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        UserAvatar(item.user.avatarUrl, size = 42)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.user.name, color = colors.textStrong, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            item.description?.let {
                Text(it, color = colors.brownPrimary.copy(alpha = 0.65f), fontSize = 12.sp)
            }
        }
        if (onMessageClick != null) {
            SmallActionButton(i18n("發消息"), onMessageClick)
        }
    }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
}

