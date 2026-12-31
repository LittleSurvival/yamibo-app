package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.User
import io.github.littlesurvival.dto.page.Friend
import io.github.littlesurvival.dto.page.FriendRequest
import io.github.littlesurvival.dto.page.FriendRequestPage
import io.github.littlesurvival.dto.page.UserSpaceFriendPage
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n

@Composable
internal fun FriendRequestCard(
    item: FriendRequest,
    page: FriendRequestPage,
    onUserClick: () -> Unit,
    onChanged: () -> Unit,
) {
    val colors = YamiboTheme.colors
    val repository = LocalUserSpaceRepository.current
    var accepting by remember(item) { mutableStateOf(false) }
    var declining by remember(item) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        UserAvatar(item.user.avatarUrl, size = 42, modifier = Modifier.clickable(onClick = onUserClick))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.user.name, Modifier.clickable(onClick = onUserClick), color = colors.textStrong)
            Text(item.timeCreate.text, color = colors.textDark, fontSize = 12.sp)
            if (item.note.isNotBlank()) Text(item.note, color = colors.textOnBackground)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                YamiboActionChip(i18n("接受申請"), { accepting = true }, selected = true)
                YamiboActionChip(i18n("拒絕"), { declining = true })
            }
        }
    }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.35f))
    if (accepting) {
        // Fetch the applicant's current form before showing the actual acceptance button.
        AddFriendDialog(item.user, onDismiss = { accepting = false }, onAdded = {
            accepting = false
            onChanged()
        }, incomingOnly = true)
    }
    if (declining) AccountActionDialog(
        title = i18n("拒絕好友申請"),
        confirm = i18n("拒絕"),
        success = i18n("已拒絕好友申請"),
        formHash = page.formHash,
        onDismiss = { declining = false },
        onSuccess = {
            declining = false
            onChanged()
        },
        submit = { repository.declineFriend(item.user.uid, it) },
    ) {
        Text(i18n("拒絕 {} 的好友申請？", item.user.name))
    }
}

internal enum class FriendAction { Group, Note, Remove, Unblock }

@Composable
internal fun FriendManagementDialog(
    item: Friend,
    page: UserSpaceFriendPage,
    initialAction: FriendAction? = null,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val repository = LocalUserSpaceRepository.current
    val colors = YamiboTheme.colors
    val uid = item.user.uid
    val groups = page.friendGroups.orEmpty()
    val initialGroup = groups.firstOrNull { it.groupId == item.groupId }
    var action by remember(item) { mutableStateOf(if (page.type == "blacklist") FriendAction.Unblock else initialAction) }
    var group by remember(item) { mutableStateOf(initialGroup) }
    var note by remember(item) { mutableStateOf(item.description) }
    val selected = action
    if (selected == null) {
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = colors.creamSurface,
            titleContentColor = colors.textStrong,
            textContentColor = colors.textOnSurface,
            title = { Text(item.user.name) },
            confirmButton = { YamiboActionChip(i18n("關閉"), onDismiss) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (groups.isNotEmpty()) YamiboActionChip(i18n("變更好友分組"), { action = FriendAction.Group })
                    YamiboActionChip(i18n("修改好友備註"), { action = FriendAction.Note })
                    YamiboActionChip(i18n("解除好友"), { action = FriendAction.Remove })
                }
            },
        )
        return
    }
    val title = when (selected) {
        FriendAction.Group -> i18n("變更好友分組")
        FriendAction.Note -> i18n("修改好友備註")
        FriendAction.Remove -> i18n("解除好友")
        FriendAction.Unblock -> i18n("解除封鎖")
    }
    AccountActionDialog(
        title = title,
        confirm = if (selected == FriendAction.Note || selected == FriendAction.Group) i18n("儲存") else title,
        success = i18n("好友狀態已更新"),
        onDismiss = onDismiss,
        onSuccess = onChanged,
        formHash = page.formHash,
        enabled = when (selected) {
            FriendAction.Group -> group != null && group != initialGroup
            FriendAction.Note -> note != item.description && (note.isEmpty() || note.isNotBlank())
            else -> true
        },
        submit = { hash ->
            when (selected) {
                FriendAction.Remove -> repository.removeFriend(uid, hash)
                FriendAction.Unblock -> repository.unblockUser(uid, hash)
                FriendAction.Group -> repository.changeFriendGroup(uid, requireNotNull(group).groupId, hash)
                FriendAction.Note -> repository.editFriendNote(uid, note, hash)
            }
        },
    ) { busy ->
        Text(item.user.name.ifBlank { "UID ${uid.value}" })
        when (selected) {
            FriendAction.Remove -> Text(i18n("將同時解除雙方的好友關係，確定繼續？"))
            FriendAction.Unblock -> Text(i18n("解除封鎖後不會自動恢復好友關係。"))
            FriendAction.Note -> {
                YamiboTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = i18n("好友備註"),
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
                YamiboActionChip(i18n("清除備註"), { note = "" }, enabled = !busy && note.isNotEmpty())
            }
            FriendAction.Group -> groups.forEach { option ->
                YamiboActionChip(option.name, { group = option }, selected = group == option, enabled = !busy)
            }
        }
    }
}

@Composable
internal fun BlockUserDialog(user: User, onDismiss: () -> Unit, onChanged: () -> Unit) {
    val repository = LocalUserSpaceRepository.current
    AccountActionDialog(
        title = i18n("加入黑名單"),
        confirm = i18n("封鎖"),
        success = i18n("已加入黑名單"),
        onDismiss = onDismiss,
        onSuccess = onChanged,
        submit = { repository.blockUser(user.name, it) },
    ) {
        Text(i18n("確定封鎖 {}？若你們已是好友，將同時解除雙方的好友關係。", user.name))
    }
}
