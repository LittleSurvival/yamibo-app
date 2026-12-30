package me.thenano.yamibo.yamibo_app.userspace.album.components

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.text.font.FontWeight
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.AlbumPhotoDestination
import io.github.littlesurvival.dto.model.AlbumSummary
import io.github.littlesurvival.dto.response.AlbumPhotoFormResponse
import io.github.littlesurvival.dto.value.AlbumId
import io.github.littlesurvival.dto.value.FormHash
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSingleSelectRow
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboPageNavigation
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpaceDialog
import me.thenano.yamibo.yamibo_app.userspace.blog.components.SpaceDialogForm
import me.thenano.yamibo.yamibo_app.userspace.blog.components.rememberSpaceSubmission
import me.thenano.yamibo.yamibo_app.userspace.blog.components.visibilityLabel

@Composable
internal fun DeleteAlbumDialog(albumId: AlbumId, onDismiss: () -> Unit, onDeleted: () -> Unit) {
    val albums = LocalBlogRepository.current.albums
    SpaceDialogForm(i18n("刪除相簿"), onDismiss, { albums.albumForm(albumId) }) { form ->
        AlbumTransferDialog(requireNotNull(form.album), form.formHash, null, onDismiss, onDeleted)
    }
}

/** A move and an album deletion both require an explicit destination and the same visibility review. */
@Composable
internal fun AlbumTransferDialog(
    source: AlbumSummary,
    hash: FormHash,
    photoForm: AlbumPhotoFormResponse?,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
) {
    val albums = LocalBlogRepository.current.albums
    val feedback = LocalAppFeedbackController.current
    val action = rememberSpaceSubmission()
    val title = if (photoForm == null) i18n("刪除相簿") else i18n("移動照片")
    var page by remember { mutableIntStateOf(1) }
    var destination by remember { mutableStateOf<AlbumSummary?>(null) }
    var deletePhotos by remember { mutableStateOf(false) }
    var visibilityConflict by remember { mutableStateOf(false) }
    val target = destination

    if (target == null && !deletePhotos) {
        key(page) {
            SpaceDialogForm(title, onDismiss, { albums.fetchAlbums(page) }) { list ->
                SpaceDialog(title, onDismiss, action) {
                    if (photoForm == null) {
                        Text(i18n("請選擇刪除「{}」後如何處理 {} 張照片。", source.name, source.pictureCount))
                        YamiboActionChip(i18n("連同全部照片刪除"), { deletePhotos = true })
                    }
                    Text(i18n("移動到"), fontWeight = FontWeight.SemiBold)
                    val targets = (listOf(list.defaultAlbum) + list.albums).filter { it.albumId != source.albumId }
                    if (targets.isEmpty()) Text(i18n("本頁沒有其他相簿"))
                    targets.forEach { album ->
                        YamiboSingleSelectRow(
                            label = i18n("{} · {}", album.name, visibilityLabel(album.friend)),
                            selected = false,
                            onClick = { destination = album },
                        )
                    }
                    YamiboPageNavigation(list.pagination) { page = it }
                }
            }
        }
        return
    }

    fun rejected(failure: YamiboResult.ApiFailure): Boolean {
        if (target == null || failure.statusCode != 409 || failure.code != "album_visibility_change") return false
        visibilityConflict = true
        return true
    }

    val confirm = when {
        visibilityConflict -> i18n("同意變更可見範圍")
        photoForm != null -> i18n("確認移動")
        deletePhotos -> i18n("確認永久刪除")
        else -> i18n("移動並刪除相簿")
    }
    SpaceDialog(
        title, onDismiss, action, confirm = confirm,
        onConfirm = {
            val allowChange = visibilityConflict
            visibilityConflict = false
            if (photoForm == null) {
                val operation = if (target != null) AlbumPhotoDestination.MoveTo(target.albumId)
                    else AlbumPhotoDestination.DeletePhotos
                action.submit(
                    request = { albums.delete(source.albumId, hash, operation, allowChange) },
                    onRejected = ::rejected,
                ) { result ->
                    feedback.post(
                        if (result.destination == AlbumPhotoDestination.DeletePhotos) {
                            i18n("已刪除相簿及 {} 張照片", result.photoCount)
                        } else i18n("已移動 {} 張照片並刪除相簿", result.photoCount),
                    )
                    onDone()
                }
            } else if (target != null) {
                action.submit(
                    request = { albums.movePhoto(photoForm, target.albumId, allowChange) },
                    onRejected = ::rejected,
                ) {
                    feedback.post(i18n("照片已移至「{}」", target.name))
                    onDone()
                }
            }
        },
    ) {
        if (target == null) {
            Text(i18n("將永久刪除「{}」及其中的 {} 張照片，無法復原。", source.name, source.pictureCount))
        } else {
            if (photoForm == null) {
                Text(i18n("會將 {} 張照片移到新相簿並刪除原相簿。", source.pictureCount))
            } else {
                val photo = photoForm.photos.single()
                Text(i18n("移動「{}」", photo.title.ifBlank { photo.filename }))
            }
            Text(i18n("原相簿「{}」 · {}", source.name, visibilityLabel(source.friend)))
            Text(i18n("新相簿「{}」 · {}", target.name, visibilityLabel(target.friend)))
            if (visibilityConflict) {
                Text(
                    i18n("移動後可能有更多人看見照片。請確認你願意讓新相簿的讀者查看，再繼續。"),
                    color = YamiboTheme.colors.redAccent, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        YamiboActionChip(i18n("重新選擇"), {
            deletePhotos = false
            destination = null
            visibilityConflict = false
            action.error = null
        }, enabled = !action.busy)
    }
}
