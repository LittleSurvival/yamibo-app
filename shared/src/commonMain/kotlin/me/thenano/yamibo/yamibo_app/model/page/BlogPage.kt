package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.BlogCommentId
import io.github.littlesurvival.dto.value.BlogId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.User

@Serializable
data class BlogPage(
    val blogInfo: BlogInfo,
    val rootBlog: BlogComment,
    val blogComments: List<BlogComment>,
    val pageNav: PageNav? = null,
    val canComment: Boolean = false,
)

@Serializable
data class BlogInfo(
    val blogId: BlogId,
    val title: String,
    val totalReplies: Int? = null,
    val totalViews: Int? = null,
    val url: String = "",
)

@Serializable
data class BlogComment(
    val bcId: BlogCommentId? = null,
    val author: User,
    val contentHtml: String,
    val timeInfo: TimeInfo,
)
