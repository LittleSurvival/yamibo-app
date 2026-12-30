package me.thenano.yamibo.yamibo_app.thread.editor.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.response.NewThreadComposeResponse
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSingleSelectDialog
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.input.yamiboMessageFieldColors
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.thread.readerText
import me.thenano.yamibo.yamibo_app.thread.editor.ForumEditorState
import me.thenano.yamibo.yamibo_app.thread.editor.ThreadOptions
import me.thenano.yamibo.yamibo_app.thread.editor.availableSorts
import me.thenano.yamibo.yamibo_app.thread.editor.availableTypes

@Composable
internal fun EditorRow(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { content() }
}

@Composable
internal fun EditorFields(state: ForumEditorState) {
    val colors = YamiboTheme.colors
    val form = state.thread
    val editing = state.edit
    val enabled = !state.busy
    if (form != null && (form.modes.poll.allowed || state.poll)) {
        EditorRow {
            YamiboActionChip(i18n("一般主題"), { state.poll = false }, selected = !state.poll, enabled = enabled)
            YamiboActionChip(i18n("文字投票"), { state.poll = true }, selected = state.poll, enabled = enabled)
        }
    }
    state.reply?.quote?.let { quote ->
        Surface(color = colors.creamSurface, shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(i18n("引用 {}", quote.authorName), color = colors.brownPrimary, fontWeight = FontWeight.Bold)
                Text(
                    remember(quote) { quote.html.readerText().ifBlank { quote.bbcode } },
                    color = colors.textDark, maxLines = 4, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                )
            }
        }
    }
    if (state.anonymous == true && state.editor.allowAnonymous != true) {
        Text(i18n("目前無法匿名發表，請確認是否以帳號發表"), color = colors.redAccent)
        YamiboActionChip(i18n("改用帳號發表"), { state.anonymous = null }, enabled = enabled)
    }
    if (form != null && state.options.lostPermission(form, state.poll)) {
        Text(i18n("部分發表設定已無法使用，請確認閱讀權限和售價"), color = colors.redAccent)
        YamiboActionChip(i18n("清除已失效的發表設定"), {
            state.options.clearUnavailable(form, state.poll)
        }, enabled = enabled)
    }
    if (form != null || editing != null) {
        YamiboTextField(
            state.subject, { state.subject = it }, i18n("標題"), Modifier.fillMaxWidth(), enabled = enabled,
        )
    }
    if (form != null) ThreadClassification(state, form)
    if (editing != null) {
        Text(
            i18n("編輯原文時保留原有的匿名、格式與主題設定。"),
            color = colors.textDark, fontSize = 13.sp,
        )
        if (editing.post.isAnonymous) Text(i18n("匿名發表"), color = colors.brownPrimary)
        editing.poll?.let { poll ->
            Text(i18n("投票選項（唯讀）"), color = colors.brownPrimary)
            poll.options.forEach { Text(it.text, color = colors.textDark, fontSize = 14.sp) }
        }
    }
    OutlinedTextField(
        state.message, { state.message = it },
        label = { Text(i18n("正文")) },
        modifier = Modifier.fillMaxWidth(),
        enabled = enabled,
        minLines = 7,
        maxLines = 16,
        colors = yamiboMessageFieldColors(),
    )
    EditorTools(state)
    if (editing == null) EditorSettings(state)
    state.verification.Fields(enabled)
}

@Composable
private fun EditorTools(state: ForumEditorState) {
    val enabled = !state.busy
    var smileys by remember { mutableStateOf(false) }
    var albums by remember { mutableStateOf(false) }
    var attachments by remember { mutableStateOf(false) }
    val files = state.files
    EditorRow {
        if (state.canInsertCode) {
            YamiboActionChip(i18n("粗體"), { state.insert("[b]", "[/b]") }, enabled = enabled)
            YamiboActionChip(i18n("斜體"), { state.insert("[i]", "[/i]") }, enabled = enabled)
            YamiboActionChip(i18n("連結"), { state.insert("[url]", "[/url]") }, enabled = enabled)
            if (state.editor.allowHideCode == true) {
                YamiboActionChip(i18n("隱藏"), { state.insert("[hide]", "[/hide]") }, enabled = enabled)
            }
            if (state.editor.allowMediaCode == true) {
                YamiboActionChip(i18n("媒體"), { state.insert("[media=x,500,375]", "[/media]") }, enabled = enabled)
            }
            if (state.editor.allowImageCode) {
                YamiboActionChip(i18n("圖片網址"), { state.insert("[img]", "[/img]") }, enabled = enabled)
                YamiboActionChip(i18n("相簿選圖"), afterKeyboardDismiss { albums = true }, enabled = enabled)
            }
        }
        if (state.canInsertSmiley) {
            YamiboActionChip(i18n("表情"), afterKeyboardDismiss { smileys = true }, enabled = enabled)
        }
        if (state.limits.allowed || files.used.isNotEmpty() || files.unused.isNotEmpty() || files.changed) {
            YamiboActionChip(i18n("附件"), afterKeyboardDismiss { attachments = true }, enabled = enabled)
        }
    }
    if (files.attached.isNotEmpty() || files.removed.isNotEmpty()) {
        Text(
            i18n("將附加 {} 個檔案、移除 {} 個檔案", files.attached.size, files.removed.size),
            color = YamiboTheme.colors.brownPrimary, fontSize = 13.sp,
        )
    }
    if (smileys) SmileyDialog(onDismiss = { smileys = false }) { state.insert(it) }
    if (albums) EditorAlbumDialog(onDismiss = { albums = false }) { state.insert("[img]$it[/img]") }
    if (attachments) EditorAttachmentsDialog(state) { attachments = false }
}

@Composable
private fun ThreadClassification(state: ForumEditorState, form: NewThreadComposeResponse) {
    val options = state.options
    val enabled = !state.busy
    val types = form.availableTypes
    val sorts = form.availableSorts
    val sort = sorts.firstOrNull { it.sortId == options.sortId }
    EditorRow {
        if (types.isNotEmpty()) {
            EditorChoice(
                if (form.threadTypeRequired) i18n("主題分類（必填）") else i18n("主題分類"),
                types, types.firstOrNull { it.typeId == options.typeId }, enabled, { it.name },
            ) { options.typeId = it?.typeId }
        }
        if (sorts.isNotEmpty() && !state.poll) {
            EditorChoice(
                if (form.threadSortRequired == true) i18n("分類資訊（必填）") else i18n("分類資訊"),
                sorts, sort, enabled, { it.name },
            ) { options.selectSort(it?.sortId) }
        }
    }
    if (state.poll) {
        PollFields(options, enabled)
    } else {
        sort?.fields?.forEach { field ->
            val label = if (field.required) "${field.title} *" else field.title
            val input = options.fields[field.identifier].orEmpty()
            if (field.choices.isNotEmpty()) {
                EditorChoice(label, field.choices, field.choices.firstOrNull { it.value == input }, enabled, { it.label }) {
                    options.fields[field.identifier] = it?.value.orEmpty()
                }
            } else {
                val range = if (field.min != null || field.max != null) " (${field.min ?: ""}–${field.max ?: ""})" else ""
                YamiboTextField(
                    input, { options.fields[field.identifier] = it }, label + range,
                    modifier = Modifier.fillMaxWidth(), enabled = enabled,
                    singleLine = field.type != "textarea",
                    keyboardOptions = if (field.type == "number") numericKeyboard else KeyboardOptions.Default,
                )
            }
        }
    }
}

internal val numericKeyboard = KeyboardOptions(keyboardType = KeyboardType.Number)

@Composable
private fun PollFields(options: ThreadOptions, enabled: Boolean) {
    YamiboTextField(
        options.pollText, { options.pollText = it }, i18n("投票選項，每行一項"),
        Modifier.fillMaxWidth(), enabled = enabled, singleLine = false, minLines = 3, maxLines = 8,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        YamiboTextField(
            options.maxChoices, { options.maxChoices = it }, i18n("最多可選"), Modifier.weight(1f),
            enabled = enabled, keyboardOptions = numericKeyboard,
        )
        YamiboTextField(
            options.expiration, { options.expiration = it }, i18n("期限（天）"), Modifier.weight(1f),
            enabled = enabled, keyboardOptions = numericKeyboard,
        )
    }
    EditorRow {
        YamiboActionChip(i18n("投票後可見結果"), { options.afterVoting = !options.afterVoting }, options.afterVoting, enabled)
        YamiboActionChip(i18n("公開投票人"), { options.publicVoters = !options.publicVoters }, options.publicVoters, enabled)
    }
}

@Composable
private fun EditorSettings(state: ForumEditorState) {
    var expanded by remember { mutableStateOf(false) }
    val enabled = !state.busy
    val options = state.options
    val form = state.thread
    YamiboActionChip(i18n("發表設定"), { expanded = !expanded }, expanded, enabled)
    if (!expanded) return
    EditorRow {
        YamiboActionChip(i18n("使用簽名"), { state.signature = !state.signature }, state.signature, enabled)
        if (state.editor.allowAnonymous == true) {
            YamiboActionChip(i18n("匿名發表"), { state.anonymous = state.anonymous != true }, state.anonymous == true, enabled)
        }
        if (state.editor.allowBbCode) {
            YamiboActionChip(i18n("停用 BBCode"), { state.bbCodeOff = state.bbCodeOff != true }, state.bbCodeOff == true, enabled)
        }
        if (state.editor.allowSmilies) {
            YamiboActionChip(i18n("停用表情"), { state.smileyOff = state.smileyOff != true }, state.smileyOff == true, enabled)
        }
        YamiboActionChip(i18n("停用網址解析"), { state.parseUrlOff = state.parseUrlOff != true }, state.parseUrlOff == true, enabled)
        if (form != null) {
            YamiboActionChip(i18n("回覆通知"), { options.notify = options.notify != true }, options.notify == true, enabled)
            YamiboActionChip(i18n("隱藏回覆"), { options.hiddenReplies = options.hiddenReplies != true }, options.hiddenReplies == true, enabled)
            YamiboActionChip(i18n("倒序顯示"), { options.reverse = options.reverse != true }, options.reverse == true, enabled)
            val levels = form.readPermission.options
            if (form.readPermission.allowSet && levels.isNotEmpty()) {
                EditorChoice(
                    i18n("閱讀權限"), levels, levels.firstOrNull { it.readAccess == options.readPermission }, enabled,
                    { choice -> "${choice.readAccess} ${choice.groups.joinToString { it.name }}" },
                ) { options.readPermission = it?.readAccess }
            }
        }
    }
    if (form?.allowPostTag == true) {
        YamiboTextField(options.tags, { options.tags = it }, i18n("標籤"), Modifier.fillMaxWidth(), enabled)
    }
    val priceLimit = form?.editor?.maxPrice ?: 0
    if (!state.poll && priceLimit > 0) {
        YamiboTextField(
            options.price, { options.price = it }, i18n("帖子售價（上限 {}）", priceLimit),
            Modifier.fillMaxWidth(), enabled, keyboardOptions = numericKeyboard,
        )
    }
}

@Composable
private fun <T : Any> EditorChoice(
    title: String,
    options: List<T>,
    selected: T?,
    enabled: Boolean,
    label: (T) -> String,
    onSelect: (T?) -> Unit,
) {
    var show by remember { mutableStateOf(false) }
    YamiboActionChip(
        if (selected == null) title else "$title　${label(selected)}",
        afterKeyboardDismiss { show = true }, selected != null, enabled,
    )
    if (show) YamiboSingleSelectDialog<T?>(
        title = title,
        options = listOf(null) + options,
        selected = selected,
        onDismiss = { show = false },
        onSelect = onSelect,
        label = { item -> item?.let(label) ?: i18n("未選擇") },
        dismissOnSelect = true,
    )
}
