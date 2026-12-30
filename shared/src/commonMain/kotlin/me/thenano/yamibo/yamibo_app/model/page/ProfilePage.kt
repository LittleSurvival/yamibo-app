package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.FormHash
import io.github.littlesurvival.dto.value.UserId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.TimeInfo

@Serializable
data class ProfilePage(
    val uid: UserId,
    val username: String,
    val userGroup: String,
    val adminGroup: String? = null,
    val points: Int,
    val partner: Int,
    val totalPoints: Int,
    val avatarUrl: String?,
    val avatarBackgroundUrl: String?,
    val signatureHtml: String? = null,
    val gender: String?,
    val birthday: String?,
    val qq: String? = null,
    val birthplace: String? = null,
    val interests: String? = null,
    val education: String? = null,
    val lastRecord: String? = null,
    val graduateSchool: String? = null,
    val customTitle: String? = null,
    val homepage: String? = null,
    val onlineHours: Int,
    val registerTime: TimeInfo?,
    val lastVisit: TimeInfo?,
    val formHash: FormHash?,
    val canAddFriend: Boolean = false,
    val canSendPrivateMessage: Boolean = false,
)
