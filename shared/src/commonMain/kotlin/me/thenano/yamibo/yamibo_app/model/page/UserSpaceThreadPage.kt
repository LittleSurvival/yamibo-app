package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.PostId
import io.github.littlesurvival.dto.value.ThreadId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.ThreadSummary

@Serializable
data class UserSpaceThreadPage(
    val threads: List<ThreadSummary>,
    val pageNav: PageNav? = null
)

@Serializable
data class UserSpaceThreadReplyPage(
    val replies: List<ReplyItem>,
    val pageNav: PageNav? = null
)

@Serializable
data class ReplyItem(
    val thread: ThreadSummary,
    val posts: List<ReplyPostItems>
)

@Serializable
data class ReplyPostItems(
    val tId: ThreadId,
    val pId: PostId,
    val url: String,
    val quote: String,
)
