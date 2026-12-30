package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.ForumId
import io.github.littlesurvival.dto.value.SearchId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.ThreadSummary

@Serializable
data class SearchPage(
    val searchId: SearchId? = null,
    val query: String,
    val forumId: ForumId? = null,
    val threads: List<ThreadSummary>,
    val totalCount: Int,
    val pageNav: PageNav? = null,
)
