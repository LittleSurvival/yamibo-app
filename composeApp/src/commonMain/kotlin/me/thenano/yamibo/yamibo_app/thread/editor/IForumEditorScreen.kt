package me.thenano.yamibo.yamibo_app.thread.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

/** Transient by design. Never serialize the author's source, an unfinished message or a signed form. */
class IForumEditorScreen(
    internal val fid: ForumId? = null,
    internal val tid: ThreadId? = null,
    internal val quotePid: PostId? = null,
    internal val editPid: PostId? = null,
    internal val poll: Boolean = false,
    internal val source: Post? = null,
    internal val onPublished: (() -> Unit)? = null,
) : Navigatable {
    override val id = buildId(fid?.value, tid?.value, quotePid?.value, editPid?.value, poll)
    internal val account = UserStore.accountRevision

    internal val title get() = when {
        editPid != null -> i18n("編輯帖子")
        tid == null -> i18n("發表帖子")
        quotePid != null -> i18n("引用回覆")
        else -> i18n("發表回復")
    }

    internal fun website(forum: ForumId?, asPoll: Boolean, sortId: Int?) = normalizeYamiboUrl(buildString {
        append("forum.php?mod=post&action=")
        append(when {
            editPid != null -> "edit"
            tid != null -> "reply"
            else -> "newthread"
        })
        forum?.let { append("&fid=${it.value}") }
        tid?.let { append("&tid=${it.value}") }
        editPid?.let { append("&pid=${it.value}") }
        quotePid?.let { append("&repquote=${it.value}") }
        if (asPoll) append("&special=1")
        if (sortId != null && sortId > 0) append("&sortid=$sortId")
        append("&mobile=2")
    })

    @Composable
    override fun Content() {
        val revision by UserStore.accountRevisions.collectAsState()
        key(revision) { ForumEditorScreen(this, revision == account) }
    }
}
