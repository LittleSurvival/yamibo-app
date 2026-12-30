package me.thenano.yamibo.yamibo_app.model

import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.ThreadId
import kotlinx.serialization.Serializable

@Serializable
data class ThreadSummary(
    val tid: ThreadId,
    val title: String,
    val fid: ForumId? = null,
    val attachmentType: AttachmentType? = null,
    val hasPoll: Boolean,
    val url: String,
    val author: User? = null,
    val description: String? = null,
    val replyCount: Int? = null,
    val viewCount: Int? = null,
    val tag: String? = null,
    val lastUpdate: TimeInfo? = null,
)

@Serializable
enum class AttachmentType {
    Image,
    Other,
}
