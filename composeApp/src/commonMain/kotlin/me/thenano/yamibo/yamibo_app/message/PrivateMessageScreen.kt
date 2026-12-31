package me.thenano.yamibo.yamibo_app.message

import YamiboIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ListPagination
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.page.PrivateMessage
import io.github.littlesurvival.dto.payload.DeletePrivateMessagePayload
import io.github.littlesurvival.dto.value.ConversationId
import io.github.littlesurvival.dto.value.PrivateMessageId
import io.github.littlesurvival.dto.value.UserId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAppTaskManager
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboEmptyContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboErrorContent
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.YamiboMessageInputBar
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBar
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBarIconAction
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackDuration
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackEvent
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.message.components.MailboxDeleteDialog
import me.thenano.yamibo.yamibo_app.message.controller.PrivateMessageController
import me.thenano.yamibo.yamibo_app.message.controller.PrivateMessageSendEffect
import me.thenano.yamibo.yamibo_app.message.controller.PrivateMessageState
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.navigation.StatusBarScrollToTop
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.task.AppTaskResult
import me.thenano.yamibo.yamibo_app.task.isActive
import me.thenano.yamibo.yamibo_app.thread.reader.components.post.impl.HtmlRenderer

@Composable
fun PrivateMessageScreen(
    toUser: UserId,
    titleHint: String? = null,
    directPlid: ConversationId? = null,
    initialPage: Int? = null,
) {
    val accountRevision by UserStore.accountRevisions.collectAsState()
    key(accountRevision, toUser, directPlid, initialPage) { PrivateMessageContent(toUser, titleHint, directPlid, initialPage) }
}

@Composable
private fun PrivateMessageContent(
    toUser: UserId,
    titleHint: String?,
    directPlid: ConversationId?,
    initialPage: Int?,
) {
    val errorMessages = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    val repository = LocalUserSpaceRepository.current
    val authRepository = LocalAuthRepository.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val feedbackController = LocalAppFeedbackController.current
    val appTaskManager = LocalAppTaskManager.current
    val appTasks by appTaskManager.tasks.collectAsState()
    val controller = remember(toUser, repository, feedbackController) {
        PrivateMessageController(
            errorMessages = errorMessages,
            cachedPage = { repository.getCachedPrivateMessagePage(toUser, it) },
            fetchPage = { repository.fetchPrivateMessagePage(toUser, it) },
            onRefreshFailure = { afterSend, reason ->
                feedbackController.post(
                    if (afterSend) "${i18n("訊息已送出，但更新對話失敗，請重新整理")}：${i18n(reason)}"
                    else i18n("更新對話失敗，請重新整理：{}", i18n(reason)),
                )
            },
        )
    }
    val state = controller.state
    val currentPage = controller.currentPage
    val sendTaskKey = controller.sendTaskKey
    val sendTaskState = sendTaskKey?.let(appTasks::get)
    val sending = sendTaskState?.isActive == true
    var deleting by remember { mutableStateOf<PrivateMessageId?>(null) }
    val selected = deleting
    if (selected != null && directPlid != null) {
        MailboxDeleteDialog(
            title = i18n("刪除這則私訊"),
            onDismiss = { deleting = null },
            onDeleted = {
                deleting = null
                repository.clearPrivateMessagePages(toUser)
                scope.launch { controller.refreshAfterDelete() }
            },
            payload = { DeletePrivateMessagePayload(it, directPlid, selected) },
        )
    }

    LaunchedEffect(controller) {
        if (controller.state is PrivateMessageState.Loading) controller.loadPage(initialPage)
    }
    PrivateMessageSendEffect(controller, sendTaskState)

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.creamBackground,
        topBar = {
            PrivateMessageTopBar(
                title = (state as? PrivateMessageState.Success)?.page?.target?.name?.takeIf { it.isNotBlank() }
                    ?: titleHint?.let { i18n("正在與{}聊天中......", it) }
                    ?: i18n("聊天"),
                onBack = { navigator.pop() },
                onRefresh = {
                    scope.launch { controller.loadPage(page = null, preferCache = false) }
                },
            )
        },
        bottomBar = {
            val current = state as? PrivateMessageState.Success
            PrivateMessageInputBar(
                value = controller.input,
                enabled = current != null && !sending && !controller.refreshing,
                sending = sending,
                onValueChange = { controller.input = it },
                onSend = {
                    val page = current?.page ?: return@PrivateMessageInputBar
                    val formHash = authRepository.currentFormHash()
                    val message = controller.input.trim()
                    when {
                        formHash == null -> {
                            feedbackController.post(i18n("請先登入後再發送消息"), duration = AppFeedbackDuration.Short)
                        }
                        message.isBlank() -> {
                            feedbackController.post(i18n("請輸入內容"), duration = AppFeedbackDuration.Short)
                        }
                        else -> appTaskManager.submit(
                            key = requireNotNull(sendTaskKey),
                        ) {
                            when (val result = repository.sendPrivateMessage(page.firstMessageId, page.target.uid, message, formHash)) {
                                is YamiboResult.Success -> AppTaskResult.Success()
                                else -> {
                                    val reason = i18n(errorMessages.resolve(result))
                                    AppTaskResult.Failure(
                                        message = reason,
                                        feedback = AppFeedbackEvent(reason),
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { paddingValues ->
        Box(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(colors.creamBackground),
        ) {
            when (state) {
                PrivateMessageState.Loading -> PrivateMessageLoading()
                is PrivateMessageState.Error -> PrivateMessageError(i18n(state.message)) {
                    scope.launch { controller.loadPage(currentPage, preferCache = false) }
                }
                is PrivateMessageState.Success -> MessageHistory(
                    state.page.messages,
                    state.page.pagination,
                    onDelete = if (directPlid != null && !sending && !controller.refreshing) {
                        { deleting = it }
                    } else null,
                ) { target ->
                    scope.launch { controller.loadPage(target) }
                }
            }
            if (controller.refreshing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
            }
        }
    }
}

@Composable
internal fun PrivateMessageTopBar(title: String, onBack: () -> Unit, onRefresh: () -> Unit) {
    YamiboTopBar(
        title = title,
        titleAlign = TextAlign.Center,
        titleFontSize = 18,
        onBack = onBack,
    ) {
        YamiboTopBarIconAction(YamiboIcons.Reload, i18n("刷新"), onRefresh, iconSize = 22)
    }
}

@Composable
internal fun MessageHistory(
    messages: List<PrivateMessage>,
    pagination: ListPagination,
    onDelete: ((PrivateMessageId) -> Unit)? = null,
    onPageChange: (Int) -> Unit,
) {
    val currentUser = LocalAuthRepository.current.currentUser()?.user
    val listState = rememberLazyListState()
    StatusBarScrollToTop { listState.scrollToItem(0) }
    LaunchedEffect(pagination.page, messages.lastOrNull()?.pmid) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex)
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 16.dp),
    ) {
        if (messages.isEmpty()) {
            item { EmptyPrivateMessages() }
        } else {
            items(messages, key = { it.pmid.value }) { message ->
                PrivateMessageBubble(message, currentUser, onDelete)
            }
        }
        item { YamiboPageNavigation(pageNav = pagination, onPageChange = onPageChange) }
    }
}

@Composable
private fun PrivateMessageBubble(message: PrivateMessage, currentUser: User?, onDelete: ((PrivateMessageId) -> Unit)?) {
    val colors = YamiboTheme.colors
    val isSelf = message.isSelf
    val displayName = if (isSelf) currentUser?.name ?: message.author.name else message.author.name
    val avatarUrl = if (isSelf) currentUser?.avatarUrl ?: message.author.avatarUrl else message.author.avatarUrl
    Row(
        modifier = Modifier.fillMaxWidth().then(
            if (onDelete != null && message.pmid.value > 0) Modifier.combinedClickable(
                onLongClickLabel = i18n("刪除這則私訊"),
                onLongClick = { onDelete(message.pmid) },
                onClick = {},
            ) else Modifier,
        ).padding(vertical = 8.dp),
        horizontalArrangement = if (isSelf) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (!isSelf) {
            UserAvatar(avatarUrl, size = 38)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier.fillMaxWidth(0.78f),
            horizontalAlignment = if (isSelf) Alignment.End else Alignment.Start,
        ) {
            Text(
                text = displayName,
                color = colors.textStrong,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (isSelf) TextAlign.End else TextAlign.Start,
            )
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = RoundedCornerShape(
                    topStart = if (isSelf) 12.dp else 2.dp,
                    topEnd = if (isSelf) 2.dp else 12.dp,
                    bottomStart = 12.dp,
                    bottomEnd = 12.dp,
                ),
                color = colors.creamSurface,
            ) {
                HtmlRenderer(
                    html = message.contentHtml,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = message.timeCreate.text,
                color = colors.textOnBackground.copy(alpha = 0.75f),
                fontSize = 12.sp,
                textAlign = if (isSelf) TextAlign.End else TextAlign.Start,
            )
        }
        if (isSelf) {
            Spacer(Modifier.width(8.dp))
            UserAvatar(avatarUrl, size = 38)
        }
    }
}

@Composable
private fun PrivateMessageInputBar(
    value: String,
    enabled: Boolean,
    sending: Boolean,
    onValueChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    YamiboMessageInputBar(
        value = value,
        placeholder = i18n("請輸入內容..."),
        enabled = enabled,
        sending = sending,
        sendText = i18n("發送"),
        sendingText = i18n("發送中"),
        onValueChange = onValueChange,
        onSend = onSend,
    )
}

@Composable
private fun PrivateMessageLoading() {
    YamiboLoadingContent()
}

@Composable
private fun PrivateMessageError(message: String, onRetry: () -> Unit) {
    YamiboErrorContent(message = message, onRetry = onRetry)
}

@Composable
private fun EmptyPrivateMessages() {
    YamiboEmptyContent(message = i18n("沒有找到消息"), modifier = Modifier.padding(vertical = 80.dp))
}
