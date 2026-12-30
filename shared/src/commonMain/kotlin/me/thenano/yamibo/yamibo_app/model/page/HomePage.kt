package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.ThreadId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.ForumSummary

/** Keep the fields used by existing offline snapshots across SDK versions. */
@Serializable
data class HomePage(
    val swiperImages: List<SwiperImages>,
    val categories: List<ForumCategory>,
    val yearlySummary: YearlySummary? = null,
    val hasNewMessage: Boolean = false,
)

@Serializable
data class YearlySummary(
    val name: String,
    val imageLink: String,
    val activityLink: String
)

@Serializable
data class ForumCategory(
    val title: String,
    val forums: List<ForumSummary>
)

@Serializable
data class SwiperImages(
    val imageUrl: String,
    val tId: ThreadId? = null,
)
