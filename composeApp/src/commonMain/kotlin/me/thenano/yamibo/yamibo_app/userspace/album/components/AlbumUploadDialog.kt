package me.thenano.yamibo.yamibo_app.userspace.album.components

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.core.flatMapSuccess
import io.github.littlesurvival.dto.payload.UploadFile
import io.github.littlesurvival.dto.payload.UploadPayload
import io.github.littlesurvival.dto.response.AlbumUploadConfig
import io.github.littlesurvival.dto.value.AlbumCategoryId
import io.github.littlesurvival.dto.value.AlbumId
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.input.rememberUploadPicker
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.userspace.blog.components.*
import me.thenano.yamibo.yamibo_app.util.auth.refreshFormHash
import me.thenano.yamibo.yamibo_app.util.formatDownloadedByteSize

@Composable
internal fun AlbumUploadDialog(albumId: AlbumId?, onDismiss: () -> Unit) {
    val repository = LocalBlogRepository.current.albums
    SpaceDialogForm(i18n("上傳照片"), onDismiss, { repository.uploadConfig(fromAlbum = albumId != null) }) {
        AlbumUploadForm(it, albumId, onDismiss)
    }
}

@Composable
private fun AlbumUploadForm(config: AlbumUploadConfig, initialAlbum: AlbumId?, onDismiss: () -> Unit) {
    val repository = LocalBlogRepository.current.albums
    val auth = LocalAuthRepository.current
    val feedback = LocalAppFeedbackController.current
    val action = rememberSpaceSubmission()
    val quota = config.spaceQuota
    val remaining = quota?.remainingBytes
    val maxSize = listOfNotNull(config.maxImageSize.takeIf { it > 0 }, remaining).minOrNull()
    val enabled = config.enabled && remaining != 0L
    var file by remember { mutableStateOf<UploadFile?>(null) }
    var title by remember { mutableStateOf("") }
    var albumId by remember { mutableStateOf(initialAlbum) }
    var categoryId by remember { mutableStateOf(AlbumCategoryId(0)) }
    var createPublic by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    val extensions = remember(config.imageExtensions) {
        config.imageExtensions.split(Regex("[,;|\\s]+")).map { it.removePrefix("*.").lowercase() }
            .filter(String::isNotEmpty).toSet()
    }
    val choose = rememberUploadPicker(imagesOnly = true, maxBytes = maxSize) { picked ->
        val extension = picked.filename.substringAfterLast('.', "").lowercase()
        if (extensions.isNotEmpty() && extension !in extensions) {
            file = null
            action.error = i18n("不支援此圖片格式。")
        } else {
            action.error = null
            file = picked
        }
    }
    val target = config.albums.firstOrNull { it.albumId == albumId }
    val targetValid = if (createPublic) newName.isNotBlank() && newName.trim() != "0"
        else albumId?.value == 0 || target != null
    val needsCategory = config.categoryRequired == true && categoryId.value == 0
    SpaceDialog(
        i18n("上傳照片"), onDismiss, action,
        confirm = if (enabled) i18n("確認上傳") else null,
        enabled = enabled && file != null && targetValid && !needsCategory,
        onConfirm = {
            val image = requireNotNull(file)
            val destination = albumId.takeUnless { createPublic }
            action.submit(request = {
                val hash = config.formHash?.takeIf { it.value.isNotBlank() }
                val token = if (hash != null) YamiboResult.Success(hash) else auth.refreshFormHash()
                token.flatMapSuccess {
                    repository.upload(
                        UploadPayload(
                            formHash = it,
                            file = image,
                            albumId = destination,
                            title = title.takeIf { it.isNotBlank() },
                            categoryId = categoryId.takeIf { it.value > 0 },
                            newAlbumName = newName.trim().takeIf { createPublic },
                        ),
                    )
                }
            }) {
                feedback.post(when {
                    it.status == 1 -> i18n("照片已上傳，等待審核。")
                    it.url.isBlank() -> i18n("照片已上傳，暫無預覽。")
                    else -> i18n("照片已上傳")
                })
                onDismiss()
            }
        },
    ) {
        if (!config.enabled) Text(i18n("目前帳號無法上傳照片。"))
        if (remaining == 0L) Text(i18n("相簿空間已用完。"))
        if (quota != null) {
            Text(i18n("已使用 {}", formatDownloadedByteSize(quota.usedBytes)))
            if (remaining != null) Text(i18n("剩餘 {}", formatDownloadedByteSize(remaining)))
        }
        if (!enabled) return@SpaceDialog
        if (maxSize != null) Text(i18n("單張照片上限 {}", formatDownloadedByteSize(maxSize)))
        if (extensions.isNotEmpty()) Text(i18n("允許格式 {}", extensions.joinToString("、")))
        if (initialAlbum == null) {
            SpaceChoice(
                i18n("上傳方式"), listOf(false, true), createPublic, !action.busy,
                label = { if (it) i18n("新增公開相簿") else i18n("現有相簿") },
            ) { createPublic = it }
        }
        if (createPublic) {
            SpaceInput(i18n("公開相簿名稱"), newName, !action.busy) { newName = it }
            Text(i18n("此方式會建立公開相簿，若已有同名相簿將沿用原本的可見範圍。私人照片請先建立私人相簿。"))
        } else {
            SpaceChoice(
                title = i18n("目標相簿"),
                options = (listOf(AlbumId(0)) + config.albums.map { it.albumId }).distinct(),
                selected = albumId,
                enabled = !action.busy,
                label = { id -> when {
                    id == null -> i18n("請選擇")
                    id.value == 0 -> i18n("預設相簿")
                    else -> config.albums.firstOrNull { it.albumId == id }?.name ?: i18n("相簿不可用")
                } },
            ) { albumId = it }
            if (target != null) Text(i18n("可見範圍為「{}」", visibilityLabel(target.friend)))
            else if (albumId?.value == 0) Text(i18n("預設相簿不適合存放私人照片。"))
        }
        AlbumCategoryChoice(config.categories.orEmpty(), config.categoryRequired == true, categoryId, !action.busy) {
            categoryId = it
        }
        if (needsCategory) Text(i18n("請選擇站方分類。"))
        SpaceInput(i18n("照片標題（選填）"), title, !action.busy) { title = it }
        YamiboActionChip(if (file == null) i18n("選擇照片") else i18n("重新選擇照片"), choose, enabled = !action.busy)
        file?.let { Text(it.filename) }
    }
}
