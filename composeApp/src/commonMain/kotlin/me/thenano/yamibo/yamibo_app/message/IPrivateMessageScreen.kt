package me.thenano.yamibo.yamibo_app.message

import androidx.compose.runtime.Composable
import io.github.littlesurvival.dto.page.Conversation
import io.github.littlesurvival.dto.value.ConversationId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.serialization.Serializable
import me.thenano.yamibo.yamibo_app.navigation.RestorableNavigatable
import me.thenano.yamibo.yamibo_app.navigation.RestorableScreenEntry
import me.thenano.yamibo.yamibo_app.navigation.RestorableScreenSnapshot
import me.thenano.yamibo.yamibo_app.navigation.TypedRestorableNavigatableDecoder
import me.thenano.yamibo.yamibo_app.navigation.decodeRestorePayload
import me.thenano.yamibo.yamibo_app.navigation.restoreSnapshot

@Serializable
private data class PrivateMessageRestorePayload(
    val toUser: Int? = null,
    val titleHint: String? = null,
    val plid: Int? = null,
    val directPlid: Int? = null,
    val initialPage: Int? = null,
)

/** Older servers omit pmType. Only a direct conversation has a peer or accepts replies. */
internal fun Conversation.messageScreen(): IPrivateMessageScreen? = when (pmType) {
    null, 1 -> target.uid.takeIf { it.value > 0 }?.let { peer ->
        IPrivateMessageScreen(peer, target.name, directPlid = plid.takeIf { pmType == 1 && it.value > 0 })
    }
    2 -> plid.takeIf { it.value > 0 }?.let { IPrivateMessageScreen(toUser = null, plid = it) }
    else -> null
}

@RestorableScreenEntry
class IPrivateMessageScreen(
    val toUser: UserId?,
    val titleHint: String? = null,
    val plid: ConversationId? = null,
    val directPlid: ConversationId? = null,
    val initialPage: Int? = null,
) : RestorableNavigatable {
    init {
        require(if (plid == null) toUser != null && toUser.value > 0 else toUser == null && plid.value > 0)
        require(directPlid == null || (toUser != null && directPlid.value > 0))
    }

    override val id = if (plid != null) buildId("group", plid.value, initialPage) else buildId(toUser?.value, initialPage)
    override val restoreDecoder = Decoder

    override fun toRestoreSnapshot(): RestorableScreenSnapshot = restoreSnapshot(
        decoder = restoreDecoder,
        payload = PrivateMessageRestorePayload(
            toUser = toUser?.value,
            titleHint = titleHint,
            plid = plid?.value,
            directPlid = directPlid?.value,
            initialPage = initialPage,
        ),
    )

    @Composable
    override fun Content() {
        if (plid != null) GroupMessageScreen(plid, initialPage)
        else PrivateMessageScreen(
            toUser = requireNotNull(toUser), titleHint = titleHint, directPlid = directPlid, initialPage = initialPage,
        )
    }

    companion object Decoder : TypedRestorableNavigatableDecoder<IPrivateMessageScreen>(IPrivateMessageScreen::class) {
        override fun decode(payload: String): RestorableNavigatable {
            val data = decodeRestorePayload<PrivateMessageRestorePayload>(payload)
            return IPrivateMessageScreen(
                toUser = data.toUser?.let(::UserId),
                titleHint = data.titleHint,
                plid = data.plid?.let(::ConversationId),
                directPlid = data.directPlid?.let(::ConversationId),
                initialPage = data.initialPage,
            )
        }
    }
}
