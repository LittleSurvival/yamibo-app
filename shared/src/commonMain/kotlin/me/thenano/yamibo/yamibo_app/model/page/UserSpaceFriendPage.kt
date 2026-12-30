package me.thenano.yamibo.yamibo_app.model.page

import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.User
import me.thenano.yamibo.yamibo_app.model.YamiboRoute

@Serializable
data class UserSpaceFriendPage(
    val type: YamiboRoute.UserSpace.FriendPageType,
    val users: List<UserSpaceFriendItem>,
    val pageNav: PageNav? = null
)

@Serializable
data class UserSpaceFriendItem(
    val user: User,
    val profileUrl: String,
    val canMessage: Boolean = false,
    val description: String? = null
)
