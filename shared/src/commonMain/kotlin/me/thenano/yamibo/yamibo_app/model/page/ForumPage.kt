package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.ForumFilterTypeId
import io.github.littlesurvival.dto.value.ThreadId
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.ForumSummary
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.ThreadSummary

@Serializable
data class ForumPage(
    val forum: ForumSummary,
    val pinnedItems: List<PinnedItem>,
    val subForums: List<ForumSummary>,
    val filterTypes: List<FilterType>? = null,
    val orderType: List<OrderType>? = null,
    val threads: List<ThreadSummary>,
    val pageNav: PageNav? = null,
    val canPostThread: Boolean = false,
)

@Serializable
data class FilterType(
    val name: String,
    val id: ForumFilterTypeId? = null,
)

@Serializable
data class OrderType(
    val name: String,
    val filter: String? = null,
    val orderBy: String? = null,
)

@Serializable
sealed interface PinnedItem {
    // Older disk entries use the fully qualified SDK 1.x subtype names.

    @Serializable
    @SerialName("io.github.littlesurvival.dto.page.PinnedItem.Announcement")
    data class Announcement(
        val title: String,

        val url: String
    ) : PinnedItem

    @Serializable
    @SerialName("io.github.littlesurvival.dto.page.PinnedItem.Thread")
    data class Thread(
        val tid: ThreadId,

        val title: String,

        val url: String
    ) : PinnedItem
}
