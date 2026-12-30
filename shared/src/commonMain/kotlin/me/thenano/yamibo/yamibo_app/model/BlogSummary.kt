package me.thenano.yamibo.yamibo_app.model

import io.github.littlesurvival.dto.value.BlogId
import kotlinx.serialization.Serializable

@Serializable
data class BlogSummary(
    val title: String,
    val bId: BlogId,
    val url: String,
    val description: String,
    val author: User,
    val timeInfo: TimeInfo,
)
