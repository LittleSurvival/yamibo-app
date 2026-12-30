package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.BlogClassId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.BlogSummary
import me.thenano.yamibo.yamibo_app.model.PageNav

@Serializable
data class UserSpaceBlogPage(
    val blogs: List<BlogSummary>,
    val pageNav: PageNav? = null,
    val blogClasses: List<BlogPageClassInfo> = emptyList(),
)

@Serializable
data class BlogPageClassInfo(
    val name: String,
    val id: BlogClassId,
)
