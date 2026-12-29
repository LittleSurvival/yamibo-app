package me.thenano.yamibo.yamibo_app.components.navigation

import io.github.littlesurvival.dto.model.ForumPagination
import me.thenano.yamibo.yamibo_app.i18n.i18n

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.Pagination
import me.thenano.yamibo.yamibo_app.forum.components.PageNavigation
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme

/** Lists with unknown totals only expose the directions confirmed by the server. */
@Composable
fun YamiboPageNavigation(
    pageNav: Pagination,
    onPageChange: (Int) -> Unit,
) {
    val current = pageNav.page
    val total = if (pageNav is ForumPagination) pageNav.accessiblePages else pageNav.totalPages
    if (total != null && total > 0) {
        PageNavigation(
            current = current,
            total = total,
            hasMore = pageNav.hasMore ?: (current < total),
            onPageChange = onPageChange,
        )
        return
    }
    val prevPage = (current - 1).takeIf { current > 1 }
    val nextPage = (current + 1).takeIf { pageNav.hasMore == true }
    if (prevPage == null && nextPage == null) return

    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        YamiboNavButton(i18n("上一頁"), enabled = prevPage != null) {
            prevPage?.let(onPageChange)
        }
        Spacer(Modifier.width(14.dp))
        YamiboNavButton(i18n("下一頁"), enabled = nextPage != null) {
            nextPage?.let(onPageChange)
        }
    }
}

@Composable
private fun YamiboNavButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = YamiboTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        color = if (enabled) colors.creamSurface else colors.brownLight.copy(alpha = 0.3f),
        shadowElevation = if (enabled) 2.dp else 0.dp,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
            color = if (enabled) colors.brownDeep else colors.brownLight,
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
        )
    }
}

