package me.thenano.yamibo.yamibo_app.message.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.mapSuccess
import io.github.littlesurvival.dto.model.ListPagination
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.query.FriendView
import io.github.littlesurvival.dto.value.UserId
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.userspace.components.AccountActionDialog

@Composable
internal fun NewPrivateMessageDialog(
    self: UserId,
    onDismiss: () -> Unit,
    onSent: (UserId, String?) -> Unit,
) {
    val repository = LocalUserSpaceRepository.current
    val colors = YamiboTheme.colors
    var choosing by remember { mutableStateOf<Recipients?>(null) }
    var uid by remember { mutableStateOf("") }
    var name by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    val recipient = uid.toIntOrNull()?.takeIf { it > 0 && it != self.value }?.let(::UserId)
    AccountActionDialog(
        title = i18n("發消息"),
        confirm = i18n("發送"),
        success = i18n("訊息已送出"),
        onDismiss = onDismiss,
        onSuccess = { onSent(requireNotNull(recipient), name) },
        enabled = recipient != null && text.isNotBlank(),
        submit = { hash -> repository.sendPrivateMessage(null, requireNotNull(recipient), text.trim(), hash) },
    ) { busy ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Recipients.entries.forEach { source ->
                YamiboActionChip(source.label(), afterKeyboardDismiss { choosing = source }, enabled = !busy)
            }
        }
        YamiboTextField(
            value = uid,
            onValueChange = { input ->
                if (input.length <= 10 && input.all(Char::isDigit)) {
                    uid = input
                    name = null
                }
            },
            label = i18n("收件人 UID"),
            modifier = Modifier.fillMaxWidth(),
            enabled = !busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = uid.isNotEmpty() && recipient == null,
        )
        name?.let { Text(it, color = colors.textStrong) }
        if (uid.isNotEmpty() && recipient == null) Text(i18n("請輸入其他會員的有效 UID。"), color = colors.redAccent)
        YamiboTextField(
            text, { text = it }, i18n("訊息內容"), Modifier.fillMaxWidth(),
            enabled = !busy, singleLine = false, minLines = 3, maxLines = 8,
        )
    }
    choosing?.let { source ->
        RecipientDialog(source, self, onDismiss = { choosing = null }) { member ->
            uid = member.uid.value.toString()
            name = member.name
            choosing = null
        }
    }
}

private enum class Recipients {
    Friends, Recent;

    fun label() = when (this) {
        Friends -> i18n("我的好友")
        Recent -> i18n("最近對話")
    }
}

@Composable
private fun RecipientDialog(source: Recipients, self: UserId, onDismiss: () -> Unit, onSelect: (User) -> Unit) {
    val repository = LocalUserSpaceRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val colors = YamiboTheme.colors
    var page by remember { mutableIntStateOf(1) }
    var retry by remember { mutableIntStateOf(0) }
    var users by remember(page, retry) { mutableStateOf(emptyList<User>()) }
    var pagination by remember(page, retry) { mutableStateOf<ListPagination?>(null) }
    var error by remember(page, retry) { mutableStateOf<String?>(null) }

    LaunchedEffect(source, page, retry) {
        val result = when (source) {
            Recipients.Friends -> repository.fetchFriends(FriendView.Friends, page).mapSuccess { list ->
                list.pagination to list.users.filter { it.canMessage }.map { it.user }
            }
            Recipients.Recent -> repository.fetchPrivateMessages(page).mapSuccess { list ->
                list.pagination to list.conversations.filter { it.pmType == 1 || it.pmType == null }.map { it.target }
            }
        }
        when (result) {
            is YamiboResult.Success -> {
                users = result.value.second.filter { it.uid.value > 0 && it.uid != self }.distinctBy { it.uid }
                pagination = result.value.first
            }
            else -> error = i18n(errors.resolve(result))
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textOnSurface,
        title = { Text(source.label()) },
        confirmButton = { YamiboActionChip(i18n("取消"), onDismiss) },
        text = {
            val nav = pagination
            when {
                error != null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(error.orEmpty(), color = colors.redAccent)
                    YamiboActionChip(i18n("重試"), { retry++ })
                }
                nav == null -> YamiboLoadingContent(Modifier.size(44.dp))
                else -> LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (users.isEmpty()) item { Text(i18n("這一頁沒有可選擇的收件人。")) }
                    items(users, key = { it.uid.value }) { user ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onSelect(user) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            UserAvatar(user.avatarUrl, size = 36)
                            Column {
                                Text(user.name, color = colors.textStrong)
                                Text("UID ${user.uid.value}", color = colors.textDark, fontSize = 12.sp)
                            }
                        }
                    }
                    item { YamiboPageNavigation(nav) { page = it } }
                }
            }
        },
    )
}
