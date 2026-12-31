package me.thenano.yamibo.yamibo_app.message

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.page.GroupMessagePage
import io.github.littlesurvival.dto.value.ConversationId
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.store.auth.UserStore

/** Group conversations are read-only. Keep their history in the active screen only. */
@Composable
internal fun GroupMessageScreen(plid: ConversationId, initialPage: Int?) {
    val accountRevision by UserStore.accountRevisions.collectAsState()
    val repository = LocalUserSpaceRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val navigator = LocalNavigator.current
    key(accountRevision, plid) {
        var page by remember { mutableStateOf(initialPage) }
        var reload by remember { mutableIntStateOf(0) }
        var history by remember(page, reload) { mutableStateOf<GroupMessagePage?>(null) }
        var error by remember(page, reload) { mutableStateOf<String?>(null) }
        LaunchedEffect(page, reload) {
            when (val result = repository.fetchGroupMessagePage(plid, page)) {
                is YamiboResult.Success -> history = result.value
                else -> error = i18n(errors.resolve(result))
            }
        }
        Scaffold(
            containerColor = YamiboTheme.colors.creamBackground,
            topBar = {
                PrivateMessageTopBar(
                    title = history?.subject?.takeIf { it.isNotBlank() } ?: i18n("群聊"),
                    onBack = { navigator.pop() },
                    onRefresh = {
                        page = null
                        reload++
                    },
                )
            },
        ) { padding ->
            Box(Modifier.padding(padding).fillMaxSize()) {
                val current = history
                when {
                    current != null -> MessageHistory(current.messages, current.pagination) { page = it }
                    error != null -> YamiboErrorContent(message = error.orEmpty(), onRetry = { reload++ })
                    else -> YamiboLoadingContent()
                }
            }
        }
    }
}
