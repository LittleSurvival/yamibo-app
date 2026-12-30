package me.thenano.yamibo.yamibo_app.model

import io.github.littlesurvival.dto.value.UserId
import kotlinx.serialization.Serializable

@Serializable
data class User(
    val uid: UserId,
    val name: String,
    val avatarUrl: String? = null
)
