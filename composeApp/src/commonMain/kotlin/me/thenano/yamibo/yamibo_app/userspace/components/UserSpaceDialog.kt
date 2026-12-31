package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.inapplinknavigation.InAppLinkTarget
import me.thenano.yamibo.yamibo_app.userspace.UserSpaceScreenContent

/** A link can request a form. Only the loaded member and permissions can make the form available. */
@Composable
internal fun UserSpaceDialog(
    target: InAppLinkTarget.SpaceDialog,
    content: UserSpaceScreenContent,
    isSelf: Boolean,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val profile = (content as? UserSpaceScreenContent.Profile)?.page
    val ownProfile = isSelf && profile != null && profile.viewer.isLoggedIn &&
        profile.permissions.isSelf && profile.user.uid == profile.viewer.uid
    when (target) {
        is InAppLinkTarget.ProfileEditor -> if (ownProfile) {
            return ProfileEditorDialog(target.section, onDismiss, onChanged)
        }
        InAppLinkTarget.AvatarEditor -> if (ownProfile) {
            return AvatarEditorDialog(onDismiss, onChanged)
        }
        is InAppLinkTarget.AddFriend -> if (!isSelf && profile != null && profile.user.uid == target.userId &&
            profile.viewer.isLoggedIn && !profile.permissions.isSelf && !profile.permissions.isFriend
        ) {
            return AddFriendDialog(profile.user, onDismiss, onChanged)
        }
        is InAppLinkTarget.ManageFriend -> {
            val page = (content as? UserSpaceScreenContent.Friends)?.page
            if (isSelf && page?.type == "friend") {
                val friend = page.users.singleOrNull { it.user.uid == target.userId && it.isFriend }
                if (friend != null && (target.editNote || !page.friendGroups.isNullOrEmpty())) {
                    val action = if (target.editNote) FriendAction.Note else FriendAction.Group
                    return FriendManagementDialog(friend, page, action, onDismiss, onChanged)
                }
            }
        }
    }
    val feedback = LocalAppFeedbackController.current
    LaunchedEffect(target) {
        feedback.post(
            if (target is InAppLinkTarget.ManageFriend) i18n("此頁找不到可管理的好友，請從好友列表選擇。")
            else i18n("目前無法對此用戶執行這項操作。")
        )
        onDismiss()
    }
}
