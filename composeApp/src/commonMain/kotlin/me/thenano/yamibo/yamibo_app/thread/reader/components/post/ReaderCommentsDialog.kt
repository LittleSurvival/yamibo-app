package me.thenano.yamibo.yamibo_app.thread.reader.components.post

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.page.PostCommentPage
import io.github.littlesurvival.dto.query.PostCommentListQuery
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalThreadRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.reader.components.ReaderDialog
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.CommentRenderer

@Composable
internal fun ReaderCommentsDialog(post: Post, onDismiss: () -> Unit) {
    val threads = LocalThreadRepository.current
    val errors = LocalForumErrorMessageResolver.current
    var page by remember { mutableIntStateOf(1) }
    var retry by remember { mutableIntStateOf(0) }
    key(page, retry) {
        var result by remember { mutableStateOf<PostCommentPage?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        LaunchedEffect(post.pid) {
            when (val response = threads.fetchPostComments(PostCommentListQuery(post.tid, post.pid, page))) {
                is YamiboResult.Success -> result = response.value
                else -> error = i18n(errors.resolve(response))
            }
        }
        ReaderDialog(
            title = i18n("第 {} 樓的點評", post.floor),
            onDismiss = onDismiss,
            error = error,
        ) {
            val comments = result
            val info = comments?.pagination
            val hasNext = info?.hasMore ?: info?.totalPages?.let { page < it }
                ?: (info != null && info.pageSize > 0 && comments.comments.size >= info.pageSize)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                YamiboActionChip(i18n("上一頁"), { page-- }, enabled = page > 1)
                Text(info?.totalPages?.let { "$page / $it" } ?: i18n("第 {} 頁", page))
                YamiboActionChip(i18n("下一頁"), { page++ }, enabled = hasNext)
            }
            when {
                error != null -> YamiboActionChip(i18n("重試"), { retry++ })
                comments == null -> Text(i18n("載入中"))
                comments.comments.isEmpty() -> Text(i18n("暫無點評"))
                else -> CommentRenderer(comments.comments)
            }
        }
    }
}
