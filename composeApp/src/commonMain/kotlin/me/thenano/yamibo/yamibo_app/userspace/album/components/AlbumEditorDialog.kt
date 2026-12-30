package me.thenano.yamibo.yamibo_app.userspace.album.components

import androidx.compose.material3.Text
import androidx.compose.runtime.*
import io.github.littlesurvival.dto.model.AlbumCategory
import io.github.littlesurvival.dto.model.AlbumPrivacy
import io.github.littlesurvival.dto.payload.CreateAlbumPayload
import io.github.littlesurvival.dto.payload.UpdateAlbumPayload
import io.github.littlesurvival.dto.response.AlbumFormResponse
import io.github.littlesurvival.dto.value.AlbumCategoryId
import io.github.littlesurvival.dto.value.AlbumId
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalBlogRepository
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.userspace.blog.components.*

@Composable
internal fun AlbumEditorDialog(albumId: AlbumId?, onDismiss: () -> Unit, onSaved: (AlbumId) -> Unit) {
    val albums = LocalBlogRepository.current.albums
    val title = if (albumId == null) i18n("新增相簿") else i18n("編輯相簿")
    SpaceDialogForm(title, onDismiss, { albums.albumForm(albumId) }) { form ->
        AlbumEditor(title, form, onDismiss, onSaved)
    }
}

@Composable
private fun AlbumEditor(
    title: String,
    form: AlbumFormResponse,
    onDismiss: () -> Unit,
    onSaved: (AlbumId) -> Unit,
) {
    val albums = LocalBlogRepository.current.albums
    val feedback = LocalAppFeedbackController.current
    val action = rememberSpaceSubmission()
    val original = form.album
    var name by remember { mutableStateOf(original?.name.orEmpty()) }
    var description by remember { mutableStateOf(original?.description.orEmpty()) }
    var categoryId by remember { mutableStateOf(original?.categoryId ?: AlbumCategoryId(0)) }
    var visibility by remember { mutableStateOf<Int?>(null) }
    var password by remember { mutableStateOf("") }
    var readers by remember { mutableStateOf(original?.targetNames.orEmpty()) }
    val privacy = AlbumPrivacy.entries.firstOrNull { it.value == visibility }
    val targetNames = readers.readerNames().takeIf { privacy == AlbumPrivacy.Selected }
    val newPassword = password.takeIf { privacy == AlbumPrivacy.Password }
    val changedPrivacy = privacy?.takeIf { it != original?.privacy }
    val changedCategory = categoryId.takeIf { it.value != (original?.categoryId?.value ?: 0) }
    val changedName = name.trim().takeIf { it != original?.name }
    val changedDescription = description.takeIf { it != original?.description.orEmpty() }
    val changed = changedName != null || changedDescription != null || changedCategory != null ||
        changedPrivacy != null || targetNames != null || newPassword != null
    val invalid = when {
        name.isBlank() || name.trim() == "0" -> i18n("請輸入有效的相簿名稱。")
        original == null && privacy == null -> i18n("請先選擇可見範圍。")
        targetNames != null && targetNames.isEmpty() -> i18n("請填寫讀者帳號。")
        newPassword != null && (newPassword.isBlank() || newPassword.trim() != newPassword || newPassword == "0" ||
            newPassword.count { !it.isLowSurrogate() } > 10 || newPassword.any { it in "<>\"&" }) ->
            i18n("密碼限 1 至 10 字，請避免特殊符號、首尾空格或單個 0。")
        form.categoryRequired == true && categoryId.value == 0 -> i18n("請選擇站方分類。")
        else -> null
    }
    SpaceDialog(
        title, onDismiss, action, confirm = i18n("儲存"),
        enabled = changed && invalid == null,
        onConfirm = {
            action.submit(request = {
                if (original == null) {
                    albums.create(
                        CreateAlbumPayload(
                            form.formHash, name.trim(), requireNotNull(privacy), changedDescription, changedCategory,
                            targetNames = targetNames, password = newPassword,
                        ),
                    )
                } else {
                    albums.update(
                        original.albumId,
                        UpdateAlbumPayload(
                            form.formHash, changedName, changedDescription, changedCategory, changedPrivacy,
                            targetNames = targetNames, password = newPassword,
                        ),
                    )
                }
            }) {
                feedback.post(when {
                    original != null -> i18n("已更新相簿")
                    it.created == true -> i18n("已新增相簿，請確認可見範圍再上傳。")
                    else -> i18n("可能沿用同名相簿，請先核對可見範圍。")
                })
                onSaved(it.albumId)
            }
        },
    ) {
        SpaceInput(i18n("相簿名稱"), name, !action.busy) { name = it }
        SpaceInput(i18n("相簿描述"), description, !action.busy, lines = 3) { description = it }
        AlbumCategoryChoice(form.categories, form.categoryRequired == true, categoryId, !action.busy) { categoryId = it }
        SpacePrivacy(
            original != null, original?.friend, visibility, { visibility = it },
            readers, { readers = it }, password, { password = it }, !action.busy,
        )
        if (invalid != null) Text(invalid)
    }
}

@Composable
internal fun AlbumCategoryChoice(
    categories: List<AlbumCategory>,
    required: Boolean,
    selected: AlbumCategoryId,
    enabled: Boolean,
    onSelect: (AlbumCategoryId) -> Unit,
) {
    if (categories.isEmpty() && !required) return
    val options = categories.map { it.categoryId }.filter { it.value > 0 }
    SpaceChoice(
        title = i18n("站方分類"),
        options = if (required) options else listOf(AlbumCategoryId(0)) + options,
        selected = selected,
        enabled = enabled,
        label = { id -> categories.firstOrNull { it.categoryId == id }?.name ?: i18n("未分類") },
        onSelect = onSelect,
    )
}
