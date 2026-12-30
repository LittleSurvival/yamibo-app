package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.FavoriteId
import io.github.littlesurvival.dto.value.ThreadId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav

@Serializable
data class FavoritePage(
    val type: FavoriteType,
    val items: List<FavoriteItem>,
    val pageNav: PageNav? = null
)

@Serializable
data class FavoriteItem(
    val name: String,
    val url: String,
    val favId: FavoriteId,
    val targetId: Int? = null,
) {
    fun toThreadId(): ThreadId? {
        return (targetId ?: Regex("""(?:[?&]tid=|thread-)(\d+)""").find(url)?.groupValues?.get(1)?.toIntOrNull())
            ?.takeIf { it > 0 }?.let(::ThreadId)
    }
}

@Serializable
data class AddFavoriteResult(
    val message: String,
    val favId: FavoriteId? = null,
)

@Serializable
enum class FavoriteType(val typeName: String, val typeId: String) {
    Thread("帖子", "thread"),
    Forum("版块", "forum"),
    Group("群组", "group"),
    Blog("日志", "blog"),
    Album("相册", "album")
}
