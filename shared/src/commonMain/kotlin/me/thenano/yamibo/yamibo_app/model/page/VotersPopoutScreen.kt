package me.thenano.yamibo.yamibo_app.model.page

import io.github.littlesurvival.dto.value.PollOptionId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.model.PageNav
import me.thenano.yamibo.yamibo_app.model.User

@Serializable
data class VotersPopoutScreen(
    val pollOptions: List<VotersPollOption>,
    val selectedPollOptionId: PollOptionId,
    val voters: List<User>,
    val pageNav: PageNav? = null,
)

@Serializable
data class VotersPollOption(
    val id: PollOptionId,
    val name: String,
)
