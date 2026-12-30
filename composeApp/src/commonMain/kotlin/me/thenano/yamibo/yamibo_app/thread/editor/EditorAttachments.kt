package me.thenano.yamibo.yamibo_app.thread.editor

import androidx.compose.runtime.*
import io.github.littlesurvival.dto.model.EditorAttachment
import io.github.littlesurvival.dto.model.PostAttachments
import io.github.littlesurvival.dto.model.PostEditor
import io.github.littlesurvival.dto.payload.AttachmentMetadata
import io.github.littlesurvival.dto.payload.PostAttachmentChanges
import io.github.littlesurvival.dto.response.ForumAttachmentListResponse
import io.github.littlesurvival.dto.response.ForumAttachmentUploadResponse
import io.github.littlesurvival.dto.value.AttachmentId
import me.thenano.yamibo.yamibo_app.i18n.i18n

private val inlineFile = Regex("""\[(attach(?:img)?)(?:=[^\]\r\n]+)?]\s*(\d+)\s*\[/\1]""", RegexOption.IGNORE_CASE)

internal fun String.withoutFiles(ids: Collection<AttachmentId>): String =
    if (ids.isEmpty()) this else inlineFile.replace(this) { match ->
        if (match.groupValues[2].toIntOrNull()?.let(::AttachmentId) in ids) "" else match.value
    }

/** Only explicit selections are submitted. Used files stay bound unless removal is confirmed. */
internal class EditorAttachments {
    val unused = mutableStateMapOf<AttachmentId, EditorAttachment>()
    val used = mutableStateMapOf<AttachmentId, EditorAttachment>()
    val attached = mutableStateListOf<AttachmentId>()
    val removed = mutableStateListOf<AttachmentId>()
    val metadata = mutableStateMapOf<AttachmentId, AttachmentMetadata>()
    private val uploaded = mutableStateMapOf<AttachmentId, Long>()
    val changed get() = attached.isNotEmpty() || removed.isNotEmpty() || metadata.isNotEmpty() || uploaded.isNotEmpty()

    fun onForm(form: PostAttachments) {
        used.clear()
        unused.clear()
        uploaded.clear()
        for (item in form.used.orEmpty()) used[item.aid] = item
        for (item in form.unused) {
            unused[item.aid] = EditorAttachment(
                item.aid, item.filename, item.fileSize, item.isImage, item.description, item.price, item.readPermission,
                unused = true,
            )
        }
    }

    fun update(list: ForumAttachmentListResponse, imagesOnly: Boolean, editing: Boolean) {
        unused.filterValues { it.isImage == imagesOnly }.keys.forEach { unused.remove(it) }
        for (item in list.attachments) {
            if (item.unused != false && item.aid !in used) unused[item.aid] = item
        }
        if (!editing) return
        // The AJAX lists do not grant removal. Only the author's current signed form can do that.
        for (item in list.usedAttachments.orEmpty()) {
            unused.remove(item.aid)
            used[item.aid] = item.copy(canDelete = used[item.aid]?.canDelete)
        }
    }

    fun add(file: ForumAttachmentUploadResponse) {
        uploaded[file.aid] = file.fileSize
        unused[file.aid] = EditorAttachment(file.aid, file.filename, file.fileSize, file.isImage, unused = true)
        if (file.aid !in attached) attached.add(file.aid)
    }

    fun forget(id: AttachmentId) {
        uploaded.remove(id)
        unused.remove(id)
        attached.remove(id)
        metadata.remove(id)
    }

    fun availableUploads(limits: PostAttachments) = limits.remainingCount?.let { (it - uploaded.size).coerceAtLeast(0) }

    fun maxUploadBytes(limits: PostAttachments): Long? {
        val remaining = limits.remainingBytes?.let { (it - uploaded.values.sum()).coerceAtLeast(0L) }
        return listOfNotNull(limits.maxSize.takeIf { it > 0 }, remaining).minOrNull()
    }

    fun inlineIds(text: String) = inlineFile.findAll(text)
        .mapNotNull { it.groupValues[2].toIntOrNull()?.let(::AttachmentId) }.toSet()

    /** A refreshed form can revoke permission or omit an attachment selected on an earlier attempt. */
    fun invalidSelections(limits: PostAttachments, editor: PostEditor) = buildSet {
        removed.filterTo(this) { used[it]?.canDelete != true }
        attached.filterTo(this) { id ->
            val file = unused[id]
            file == null || !limits.allowed || !(if (file.isImage) limits.imagesAllowed else limits.filesAllowed)
        }
        val priceLimit = editor.maxPrice ?: 0
        for ((id, patch) in metadata) {
            val price = patch.price
            if (id !in used && id !in unused ||
                patch.readPermission != null && editor.allowSetAttachmentPermission != true ||
                price != null && (priceLimit <= 0 || price > priceLimit)
            ) add(id)
        }
    }

    fun dropSelections(ids: Set<AttachmentId>) {
        attached.removeAll(ids)
        removed.removeAll(ids)
        for (id in ids) metadata.remove(id)
    }

    fun validationError(limits: PostAttachments, text: String, editor: PostEditor): String? {
        if (invalidSelections(limits, editor).isNotEmpty()) return i18n("附件狀態已變更，請重新選擇附件")
        val selected = (attached + inlineIds(text).filter { it in unused }).toSet() - used.keys
        if (selected.isNotEmpty() && !limits.allowed) return i18n("此版面不允許新增附件")
        if (selected.any { id ->
                val item = unused[id]
                item != null && !(if (item.isImage) limits.imagesAllowed else limits.filesAllowed)
            }) return i18n("此版面不支援這種附件格式")
        if (selected.isNotEmpty() && limits.maxCount > 0 && selected.size + used.size - removed.size > limits.maxCount) {
            return i18n("附件數量不得超過 {} 個", limits.maxCount)
        }
        return null
    }

    fun changes(text: String): PostAttachmentChanges? {
        val inline = inlineIds(text)
        val ids = attached.filterNot { it in inline }
        val edits = metadata.values.filter { change ->
            change.aid !in removed && (change.aid in used || change.aid in inline || change.aid in ids)
        }
        if (ids.isEmpty() && edits.isEmpty()) return null
        return PostAttachmentChanges(ids.ifEmpty { null }, edits.ifEmpty { null })
    }
}
