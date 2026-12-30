package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.dto.model.EditableProfileField
import io.github.littlesurvival.dto.model.ProfileFieldType
import io.github.littlesurvival.dto.model.ProfileFieldValue
import io.github.littlesurvival.dto.model.ProfilePrivacy
import io.github.littlesurvival.dto.value.ProfileFieldId
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboMultiSelectDialog
import me.thenano.yamibo.yamibo_app.components.controls.YamiboSingleSelectDialog
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.yamiboMessageFieldColors
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n

private fun ProfilePrivacy.label() = when (this) {
    ProfilePrivacy.Public -> i18n("公開")
    ProfilePrivacy.Friends -> i18n("僅好友")
    ProfilePrivacy.Private -> i18n("僅自己")
}

private fun EditableProfileField.labelFor(option: String): String = when {
    option.isEmpty() -> i18n("未設定")
    id != ProfileFieldId.Gender -> option
    option == "1" -> i18n("男")
    option == "2" -> i18n("女")
    else -> i18n("保密")
}

@Composable
internal fun ProfileEditorField(
    field: EditableProfileField,
    value: ProfileFieldValue,
    privacy: ProfilePrivacy?,
    onValue: (ProfileFieldValue) -> Unit,
    onPrivacy: (ProfilePrivacy) -> Unit,
    busy: Boolean,
) {
    val colors = YamiboTheme.colors
    val editable = !busy && field.readOnly != true
    var choosing by remember { mutableStateOf(false) }
    var choosingPrivacy by remember { mutableStateOf(false) }
    HorizontalDivider(color = colors.brownLight.copy(alpha = 0.3f))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = field.label + if (field.required == true) " *" else "",
            modifier = Modifier.weight(1f),
            color = colors.textStrong,
            fontWeight = FontWeight.SemiBold,
        )
        if (privacy != null) {
            YamiboActionChip(privacy.label(), { choosingPrivacy = true }, enabled = editable)
            if (choosingPrivacy) YamiboSingleSelectDialog(
                title = i18n("可見範圍"),
                options = ProfilePrivacy.entries,
                selected = privacy,
                label = { it.label() },
                onDismiss = { choosingPrivacy = false },
                onSelect = onPrivacy,
                dismissOnSelect = true,
            )
        }
    }
    val hints = listOfNotNull(
        if (field.readOnly == true) i18n("唯讀") else null,
        if (field.invisible == true) i18n("不公開顯示") else null,
        when {
            field.pending == true -> i18n("修改待審中，目前顯示已發表的內容")
            field.needsVerification == true -> i18n("修改後需審核")
            else -> null
        },
    )
    if (hints.isNotEmpty()) Text(hints.joinToString(" · "), color = colors.textDark, fontSize = 12.sp)
    when (value) {
        is ProfileFieldValue.Text -> if (field.type == ProfileFieldType.Radio || field.type == ProfileFieldType.Select) {
            val options = if (field.required == true || field.id == ProfileFieldId.Gender) field.choices
                else listOf("") + field.choices
            YamiboActionChip(field.labelFor(value.text), { choosing = true }, enabled = editable && options.isNotEmpty())
            if (choosing) YamiboSingleSelectDialog(
                title = field.label,
                options = options.distinct(),
                selected = value.text,
                label = { field.labelFor(it) },
                onSelect = { onValue(ProfileFieldValue.Text(it)) },
                onDismiss = { choosing = false },
                dismissOnSelect = true,
            )
        } else {
            OutlinedTextField(
                value = value.text,
                onValueChange = { onValue(ProfileFieldValue.Text(it)) },
                singleLine = field.type != ProfileFieldType.TextArea,
                enabled = editable,
                colors = yamiboMessageFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        is ProfileFieldValue.Multiple -> {
            YamiboActionChip(
                text = value.values.joinToString("、").ifBlank { i18n("未設定") },
                onClick = { choosing = true },
                enabled = editable && field.choices.isNotEmpty(),
            )
            if (choosing) YamiboMultiSelectDialog(
                title = field.label,
                options = field.choices,
                selected = value.values.toSet(),
                label = { it },
                onConfirm = {
                    choosing = false
                    val original = field.value as ProfileFieldValue.Multiple
                    onValue(if (it == original.values.toSet()) original else ProfileFieldValue.Multiple(it.toList()))
                },
                onCancel = { choosing = false },
                onDismissRequest = { choosing = false },
            )
        }
        is ProfileFieldValue.Date -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumberField(i18n("年"), value.year, 9999, editable) { onValue(value.copy(year = it)) }
                NumberField(i18n("月"), value.month, 12, editable) { onValue(value.copy(month = it)) }
                NumberField(i18n("日"), value.day, 31, editable) { onValue(value.copy(day = it)) }
            }
            Text(i18n("留空可清除對應的年月日。"), color = colors.textDark, fontSize = 12.sp)
        }
    }
}

@Composable
private fun RowScope.NumberField(label: String, value: Int, max: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    YamiboTextField(
        value = if (value == 0) "" else value.toString(),
        onValueChange = { input ->
            if (input.isEmpty()) onChange(0)
            else input.toIntOrNull()?.takeIf { it in 0..max }?.let(onChange)
        },
        label = label,
        enabled = enabled,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.weight(1f),
    )
}
