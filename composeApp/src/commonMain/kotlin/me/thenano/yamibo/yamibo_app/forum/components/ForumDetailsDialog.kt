package me.thenano.yamibo.yamibo_app.forum.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.dto.model.FavoriteTarget
import io.github.littlesurvival.dto.page.ForumPage
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.favorite.WebsiteFavoriteButton
import me.thenano.yamibo.yamibo_app.forum.IForumScreen
import me.thenano.yamibo.yamibo_app.forum.rememberForumThreadOpener
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator

@Composable
internal fun ForumDetailsDialog(page: ForumPage, onDismiss: () -> Unit) {
    val forum = page.forum
    val colors = YamiboTheme.colors
    val navigator = LocalNavigator.current
    val opener = rememberForumThreadOpener()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(forum.name, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val boards = (page.breadcrumbs + page.recommendedGroups).distinctBy { it.fid }
                    .filter { it.fid.value > 0 && it.fid != forum.fid && it.type != "group" && it.canView != false }
                if (boards.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        boards.forEach { board ->
                            YamiboActionChip(board.name, {
                                onDismiss()
                                navigator.navigate(IForumScreen(board.fid, board.name))
                            })
                        }
                    }
                }
                val stats = forum.stats
                Text(i18n("今日 {} 帖 · {} 主題 · 共 {} 帖", stats.todayPosts, stats.threads, stats.posts))
                Text(listOfNotNull(
                    stats.rank?.let { i18n("排名 {}", it) },
                    forum.onlineCount?.let { i18n("在線 {} 人", it) },
                    i18n("{} 人收藏", forum.favoriteCount),
                ).joinToString(" · "))
                if (forum.moderators.isNotEmpty()) Text(i18n("版主 {}", forum.moderators.joinToString("、")))
                if (forum.description.isNotBlank()) Text(forum.description)
                if (forum.rulesText.isNotBlank()) {
                    Text(i18n("版規"), fontWeight = FontWeight.Bold)
                    Text(forum.rulesText)
                }
                page.announcement?.takeIf { it.displayedOnThisPage }?.let { Text(it.title) }
                page.liveThread?.let { live ->
                    YamiboActionChip(live.title, { opener.open(live.tid, live.title, fid = forum.fid) })
                }
                if (page.recommendedThreads.isNotEmpty()) {
                    Text(i18n("推薦主題"), fontWeight = FontWeight.Bold)
                    page.recommendedThreads.forEach { post ->
                        YamiboActionChip(post.title, { opener.open(post.tid, post.title) })
                    }
                }
                WebsiteFavoriteButton(
                    if (forum.isGroup) FavoriteTarget.Group(forum.fid) else FavoriteTarget.Forum(forum.fid)
                )
            }
        },
        confirmButton = { YamiboActionChip(i18n("關閉"), onDismiss) },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textOnSurface,
    )
}
