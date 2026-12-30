package me.thenano.yamibo.yamibo_app.userspace.album.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.AlbumPhoto
import io.github.littlesurvival.dto.model.SpaceCommentTarget
import io.github.littlesurvival.dto.page.AlbumPhotoPage
import io.github.littlesurvival.dto.response.AlbumPhotoFormResponse
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.navigation.LocalNavigator
import me.thenano.yamibo.yamibo_app.thread.image.ImageViewer
import me.thenano.yamibo.yamibo_app.userspace.blog.ISpaceCommentScreen
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpaceDialog
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpaceDialogForm
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpaceInput
import me.thenano.yamibo.yamibo_app.userspace.blog.components.rememberSpaceSubmission
import me.thenano.yamibo.yamibo_app.userspace.blog.components.visibilityLabel
import me.thenano.yamibo.yamibo_app.util.formatDownloadedByteSize

@Composable
internal fun AlbumPhotoDetail(data: AlbumPhotoPage) {
    val photo = data.photos.single()
    val navigator = LocalNavigator.current
    var editing by remember { mutableStateOf(false) }
    val image = photo.url?.takeIf { it.isNotBlank() && photo.status != 1 }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(photo.title.ifBlank { photo.filename }, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        Text(i18n("{} · {}", data.album.name, visibilityLabel(data.album.friend)))
        if (image == null) {
            Text(if (photo.status == 1) i18n("照片待審核") else i18n("暫無預覽"))
        } else {
            ImageViewer(
                url = image,
                contentDescription = photo.title,
                modifier = Modifier.fillMaxWidth(),
                isDarkTheme = YamiboTheme.colors.creamBackground.luminance() < 0.5f,
            )
        }
        Text(listOfNotNull(photo.timeCreate.text, photo.size?.let(::formatDownloadedByteSize)).joinToString(" · "))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            YamiboActionChip(i18n("管理照片"), { editing = true })
            if (image != null) {
                YamiboActionChip(i18n("留言"), {
                    navigator.navigate(ISpaceCommentScreen(SpaceCommentTarget.Photo(photo.pictureId)))
                })
            }
        }
    }
    if (editing) {
        PhotoManagementDialog(photo, onDismiss = { editing = false }) {
            editing = false
            navigator.pop()
        }
    }
}

@Composable
internal fun PhotoManagementDialog(photo: AlbumPhoto, onDismiss: () -> Unit, onRemoved: () -> Unit) {
    val albums = LocalBlogRepository.current.albums
    SpaceDialogForm(
        i18n("管理照片"), onDismiss, { albums.photoForm(photo.albumId, photo.pictureId) },
    ) { form ->
        PhotoManagementForm(form, onDismiss, onRemoved)
    }
}

private enum class PhotoAction { Rename, Cover, Move, Delete }

@Composable
private fun PhotoManagementForm(form: AlbumPhotoFormResponse, onDismiss: () -> Unit, onRemoved: () -> Unit) {
    val photo = form.photos.single()
    val albums = LocalBlogRepository.current.albums
    val feedback = LocalAppFeedbackController.current
    val action = rememberSpaceSubmission()
    var selection by remember { mutableStateOf<PhotoAction?>(null) }
    var title by remember { mutableStateOf(photo.title) }
    val label = photo.title.ifBlank { photo.filename }
    val canSetCover = photo.canSetCover == true && photo.albumId.value > 0
    val selected = selection
    if (selected == PhotoAction.Move) {
        AlbumTransferDialog(form.album, form.formHash, form, onDismiss, onRemoved)
        return
    }
    val confirm = when (selected) {
        PhotoAction.Rename -> i18n("儲存標題")
        PhotoAction.Cover -> i18n("設為封面")
        PhotoAction.Delete -> i18n("確認刪除")
        else -> null
    }
    SpaceDialog(
        i18n("管理照片"), onDismiss, action, confirm = confirm,
        enabled = selected != PhotoAction.Rename || title != photo.title,
        onConfirm = {
            action.submit(request = {
                when (selected) {
                    PhotoAction.Rename -> albums.renamePhoto(form, title)
                    PhotoAction.Cover -> albums.setCover(form)
                    PhotoAction.Delete -> albums.deletePhoto(form)
                    else -> error("Missing photo action")
                }
            }) {
                feedback.post(when {
                    selected == PhotoAction.Delete -> i18n("照片已刪除")
                    selected == PhotoAction.Cover -> i18n("已更新相簿封面")
                    it.status == 1 -> i18n("標題已送出，等待審核。")
                    else -> i18n("已更新照片標題")
                })
                if (selected == PhotoAction.Delete) onRemoved() else onDismiss()
            }
        },
    ) {
        Text(i18n("照片 #{} · {}", photo.pictureId.value, label))
        when (selected) {
            null -> {
                if (photo.canEdit == true) YamiboActionChip(i18n("修改標題"), { selection = PhotoAction.Rename })
                if (canSetCover) YamiboActionChip(i18n("設為封面"), { selection = PhotoAction.Cover })
                if (photo.canMove == true) YamiboActionChip(i18n("移動照片"), { selection = PhotoAction.Move })
                if (photo.canDelete == true) YamiboActionChip(i18n("刪除照片"), { selection = PhotoAction.Delete })
                if (photo.canEdit != true && !canSetCover && photo.canMove != true && photo.canDelete != true) {
                    Text(i18n("目前沒有可用的照片管理操作。"))
                }
            }
            PhotoAction.Rename -> SpaceInput(i18n("標題（留空可清除）"), title, !action.busy) { title = it }
            PhotoAction.Cover -> Text(i18n("將此照片設為「{}」的封面？", form.album.name))
            PhotoAction.Delete -> Text(i18n("刪除後無法復原。是否永久刪除此照片？"))
            PhotoAction.Move -> Unit
        }
    }
}
