package me.thenano.yamibo.yamibo_app.message.components

import YamiboIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.page.Notice
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlRenderer
import me.thenano.yamibo.yamibo_app.userspace.components.SmallBadge

@Composable
internal fun NoticeCard(
    item: Notice,
    onUserClick: (UserId) -> Unit,
) {
    val colors = YamiboTheme.colors
    val noticeUserId = item.author.uid.takeIf { it.value > 0 }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        if (noticeUserId == null) {
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(42.dp)
                    .background(colors.creamSurface, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = YamiboIcons.Sync,
                    contentDescription = i18n("系統消息"),
                    tint = colors.brownPrimary,
                    modifier = Modifier.width(22.dp).height(22.dp),
                )
            }
        } else {
            UserAvatar(
                item.author.avatarUrl,
                size = 42,
                modifier = Modifier.clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = { onUserClick(noticeUserId) },
                ),
                contentDescription = "Avatar",
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.isNew) {
                    SmallBadge(i18n("未讀"))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    listOf(item.type, item.category, item.timeCreate.text).filter(String::isNotBlank).distinct().joinToString(" · "),
                    color = colors.textDark, fontSize = 12.sp,
                )
            }
            Spacer(Modifier.height(3.dp))
            if (item.contentHtml.isBlank()) Text(item.contentText, color = colors.textOnBackground)
            else HtmlRenderer(html = item.contentHtml, modifier = Modifier.fillMaxWidth())
        }
    }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
}
