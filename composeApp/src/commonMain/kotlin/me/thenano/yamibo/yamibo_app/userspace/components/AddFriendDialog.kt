package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.FriendSubmitField
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.response.AddFriendResponse
import me.thenano.yamibo.yamibo_app.LocalAppTaskManager
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSingleSelectDialog
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.input.yamiboMessageFieldColors
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.feedback.AppFeedbackEvent
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.friendAction
import me.thenano.yamibo.yamibo_app.store.auth.UserStore
import me.thenano.yamibo.yamibo_app.task.AppTaskKey
import me.thenano.yamibo.yamibo_app.task.AppTaskResult
import me.thenano.yamibo.yamibo_app.task.isActive

@Composable
internal fun AddFriendDialog(
    user: User,
    onDismiss: () -> Unit,
    onAdded: () -> Unit,
    incomingOnly: Boolean = false,
) {
    val colors = YamiboTheme.colors
    val repository = LocalUserSpaceRepository.current
    val auth = LocalAuthRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val manager = LocalAppTaskManager.current
    val tasks by manager.tasks.collectAsState()
    val uid = user.uid
    val taskKey = AppTaskKey("user-add-friend:${UserStore.accountRevision}:${uid.value}")
    val submitting = tasks[taskKey]?.isActive == true
    var form by remember(uid) { mutableStateOf<AddFriendResponse?>(null) }
    var error by remember(uid) { mutableStateOf<String?>(null) }
    var submitError by remember(uid) { mutableStateOf<String?>(null) }
    var retry by remember(uid) { mutableIntStateOf(0) }

    LaunchedEffect(uid, retry) {
        error = null
        when (val result = repository.fetchAddFriendForm(uid)) {
            is YamiboResult.Success -> form = result.value
            else -> error = i18n(errors.resolve(result))
        }
    }

    AlertDialog(
        onDismissRequest = { if (!submitting) onDismiss() },
        containerColor = colors.creamSurface,
        textContentColor = colors.textOnSurface,
        confirmButton = {
            YamiboActionChip(i18n("關閉"), onDismiss, enabled = !submitting)
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val current = form
                UserAvatar(current?.target?.avatarUrl ?: user.avatarUrl, size = 72)
                Text(current?.target?.name?.ifBlank { user.name } ?: user.name, color = colors.textStrong)
                when {
                    error != null -> {
                        Text(error.orEmpty(), color = colors.redAccent)
                        YamiboActionChip(i18n("重試"), { retry++ })
                    }
                    current == null -> YamiboLoadingContent(Modifier.size(40.dp))
                    incomingOnly && current.friendAction != FriendSubmitField.Accept ->
                        Text(i18n("此好友申請已無法接受，請重新整理清單。"))
                    current.friendAction == null -> Text(current.statusMessage())
                    current.friendGroups.isEmpty() -> Text(i18n("沒有可用的好友分組"))
                    else -> FriendForm(current, submitting) { note, groupId ->
                        submitError = null
                        val hash = current.formHash ?: auth.currentFormHash()
                        if (hash == null) {
                            error = i18n("登入狀態已失效，請重新登入")
                            form = null
                            return@FriendForm
                        }
                        manager.submit(key = taskKey) {
                            when (val result = repository.addFriend(current, hash, note, groupId)) {
                                is YamiboResult.Success -> {
                                    onAdded()
                                    val message = when (result.value.messageCode) {
                                        "friends_add" -> i18n("已成為好友")
                                        "request_has_been_sent" -> i18n("好友申請已送出，等待對方回覆")
                                        else -> result.value.message.ifBlank { i18n("好友狀態已更新") }
                                    }
                                    AppTaskResult.Success(AppFeedbackEvent(message))
                                }
                                else -> {
                                    val reason = i18n(errors.resolve(result))
                                    submitError = reason
                                    AppTaskResult.Failure(message = reason)
                                }
                            }
                        }
                    }
                }
                submitError?.let { Text(it, color = colors.redAccent) }
            }
        },
    )
}

private fun AddFriendResponse.statusMessage(): String {
    val maximum = limits.maximum
    return when {
        isFriend -> i18n("你們已經是好友")
        hasOutgoingRequest == true -> i18n("好友申請已送出，等待對方回覆")
        maximum != null && maximum > 0 && limits.current >= maximum -> i18n("已達好友人數上限")
        hasIncomingRequest == true -> i18n("已收到對方的好友申請，目前無法接受")
        else -> i18n("目前無法加為好友")
    }
}

@Composable
private fun FriendForm(form: AddFriendResponse, submitting: Boolean, onSubmit: (String, Int) -> Unit) {
    val accepting = form.friendAction == FriendSubmitField.Accept
    var note by remember(form) { mutableStateOf("") }
    var selected by remember(form) {
        mutableStateOf(form.friendGroups.firstOrNull { it.groupId == 0 } ?: form.friendGroups.first())
    }
    var selecting by remember { mutableStateOf(false) }
    if (accepting) {
        Text(i18n("對方已向你送出好友申請"))
    } else {
        OutlinedTextField(
            value = note,
            onValueChange = { if (it.length <= 10) note = it },
            placeholder = { Text(i18n("附言（選填，最多 10 個字）")) },
            enabled = !submitting,
            singleLine = true,
            colors = yamiboMessageFieldColors(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    YamiboActionChip(
        text = i18n("好友分組　{}", selected.name),
        onClick = afterKeyboardDismiss { selecting = true },
        enabled = !submitting,
    )
    if (selecting) {
        YamiboSingleSelectDialog(
            title = i18n("好友分組"),
            options = form.friendGroups,
            selected = selected,
            onDismiss = { selecting = false },
            onSelect = { selected = it },
            label = { it.name },
            dismissOnSelect = true,
        )
    }
    YamiboPrimaryButton(
        text = if (accepting) i18n("接受申請") else i18n("送出好友申請"),
        busyText = i18n("處理中..."),
        enabled = true,
        busy = submitting,
        onClick = afterKeyboardDismiss { onSubmit(note, selected.groupId) },
        modifier = Modifier.fillMaxWidth(),
        fillContentWidth = true,
    )
}
