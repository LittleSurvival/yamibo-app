package me.thenano.yamibo.yamibo_app.model.page

import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.ThreadSummary

@Serializable
data class TagPage(
    val tagName: String,
    val threadSummaries : List<ThreadSummary>,
    val pageNav: PageNav? = null
)
