package me.thenano.yamibo.yamibo_app.userspace.blog.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.BlogSummary
import io.github.littlesurvival.dto.model.User
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserIdentityRow
import me.thenano.yamibo.yamibo_app.i18n.i18n

@Composable
internal fun BlogCard(
    blog: BlogSummary,
    onClick: () -> Unit,
    onUserClick: (User) -> Unit,
) {
    val colors = YamiboTheme.colors
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
        color = colors.creamSurface,
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(0.5.dp, colors.brownLight.copy(alpha = 0.35f)),
        onClick = onClick,
    ) {
        Column(Modifier.padding(14.dp)) {
            UserIdentityRow(user = blog.author, time = blog.timeCreate.text, onUserClick = onUserClick)
            Spacer(Modifier.height(10.dp))
            Text(blog.title, color = colors.textStrong, fontSize = 18.sp)
            Spacer(Modifier.height(6.dp))
            Text(
                if (blog.contentVisible == false) i18n("沒有權限存取此內容。") else blog.description,
                color = colors.textDark.copy(alpha = 0.8f),
                fontSize = 13.sp,
                lineHeight = 19.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
