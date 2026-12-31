package me.thenano.yamibo.yamibo_app.thread.editor

import io.github.littlesurvival.dto.query.ThreadOrder
import io.github.littlesurvival.dto.query.ThreadQuery
import me.thenano.yamibo.yamibo_app.forum.IForumScreen
import me.thenano.yamibo.yamibo_app.navigation.Navigatable
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.normalizeYamiboUrl
import me.thenano.yamibo.yamibo_app.thread.reader.IThreadReaderScreen

/** Keep both the editor and its caller on the stack. A review never implies success or repeats a write. */
internal class PostReview(val native: Navigatable?, path: String) {
    val website = normalizeYamiboUrl(path)
}

internal fun ForumEditorState.postReview(draft: Boolean): PostReview {
    val ownThreads = "home.php?mod=space&do=thread&view=me&type=thread"
    if (draft) return PostReview(null, "$ownThreads&filter=save")
    val tid = target.tid
    if (tid != null) {
        val pid = target.editPid
        val query = if (pid == null) ThreadQuery(tid, orderType = ThreadOrder.Descending)
        else ThreadQuery(tid, postId = pid)
        val title = reply?.thread?.title ?: edit?.thread?.subject ?: subject
        return PostReview(
            IThreadReaderScreen(tid, title, targetPid = pid, viewQuery = query, forPostReview = true),
            "forum.php?mod=viewthread&tid=${tid.value}",
        )
    }
    val forum = fid ?: return PostReview(null, ownThreads)
    return PostReview(
        IForumScreen(forum, thread?.forum?.name ?: "Forum ${forum.value}", forPostReview = true),
        "forum.php?mod=forumdisplay&fid=${forum.value}",
    )
}
