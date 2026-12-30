package me.thenano.yamibo.yamibo_app.model

import io.github.littlesurvival.dto.value.ForumId
import kotlinx.serialization.Serializable

@Serializable
data class ForumSummary(
    val fid: ForumId,
    val name: String,
    val url: String,
    val description: String? = null,
    val todayCount: Int? = null,
    val themeCount: Int? = null,
    val rank: Int? = null,
    val iconUrl: String? = null
)
