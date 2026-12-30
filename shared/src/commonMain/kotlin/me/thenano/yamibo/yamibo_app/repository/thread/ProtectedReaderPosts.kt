package me.thenano.yamibo.yamibo_app.repository.thread

import io.github.littlesurvival.dto.model.Attachment
import io.github.littlesurvival.dto.model.Post
import io.github.littlesurvival.dto.page.ThreadPage
import io.github.littlesurvival.dto.query.ForumImageQuery
import io.github.littlesurvival.dto.query.PostPasswordQuery
import io.github.littlesurvival.dto.value.AttachmentId
import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

const val PROTECTED_READER_IMAGE = "yamibo-post-image://"

/** The SDK owns the password grant. Only track which pages must stay out of persistent caches.
 * The foreground reader and background repositories use the same platform client. */
internal object ProtectedReaderPosts {
    private class Floor(val tid: ThreadId, val revision: Long) {
        val prefix = "$PROTECTED_READER_IMAGE${Uuid.random()}/"
        val allowed = MutableStateFlow(emptySet<AttachmentId>())
    }

    private val floors = MutableStateFlow(emptyMap<PostId, Floor>())

    fun unlocked(query: PostPasswordQuery, revision: Long) {
        val floor = Floor(query.threadId, revision)
        floors.update { previous ->
            if (revision != UserStore.accountRevision) previous
            else previous.filterValues { it.revision == revision } + (query.postId to floor)
        }
    }

    fun contains(page: ThreadPage): Boolean {
        val known = floors.value
        if (known.isEmpty()) return false
        val revision = UserStore.accountRevision
        return page.posts.any { post ->
            val floor = known[post.pid] ?: return@any false
            floor.tid == post.tid && (floor.revision == revision || floor.prefix in post.contentHtml)
        }
    }

    /** Mint opaque URIs only for images actually returned by this unlocked floor. */
    fun imagePrefix(post: Post): String? {
        val floor = floors.value[post.pid] ?: return null
        if (post.tid != floor.tid || floor.revision != UserStore.accountRevision) return null
        floor.allowed.value = if (!post.isReadable()) emptySet() else post.attachments.asSequence()
            .filter { it.isImage && it.canDownload && it.aid.value > 0 }.map(Attachment::aid).toSet()
        return floor.prefix
    }

    fun imageQuery(uri: String): ForumImageQuery? {
        if (!uri.startsWith(PROTECTED_READER_IMAGE)) return null
        val aid = AttachmentId(uri.substringAfterLast('/').toIntOrNull() ?: return null)
        val (pid, _) = floors.value.entries.firstOrNull { (_, floor) ->
            floor.revision == UserStore.accountRevision && aid in floor.allowed.value && uri == floor.prefix + aid.value
        } ?: return null
        return ForumImageQuery(aid, maxBytes = 32 * 1024 * 1024, postId = pid, width = 0, height = 0)
    }
}
