package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.PrivateMessageId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.TimeInfo
import me.thenano.yamibo.yamibo_app.model.User

@Serializable
data class PrivateMessagePage(
    val toUser: UserId,
    val title: String,
    val pmId: PrivateMessageId?,
    val messages: List<PrivateMessage>,
    val pageNav: PageNav? = null,
)

@Serializable
data class PrivateMessage(
    val user: User,
    val messageType: PrivateMessageType,
    val contentHtml: String,
    val timeInfo: TimeInfo
)

@Serializable
enum class PrivateMessageType {
    Self,
    Friend
}
