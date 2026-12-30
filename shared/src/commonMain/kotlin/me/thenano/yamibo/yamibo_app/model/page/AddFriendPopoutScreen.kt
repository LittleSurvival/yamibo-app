package me.thenano.yamibo.yamibo_app.model.page

import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.User

@Serializable
data class AddFriendPopoutScreen(
    val user: User,
    val availableOption: List<AddFriendOption>,
)

@Serializable
data class AddFriendOption(
    val id: Int,
    val reason: String,
)
