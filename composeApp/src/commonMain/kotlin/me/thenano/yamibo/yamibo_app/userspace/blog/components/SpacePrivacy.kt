package me.thenano.yamibo.yamibo_app.userspace.blog.components

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import me.thenano.yamibo.yamibo_app.i18n.i18n

/** Blogs and albums share Discuz's five visibility choices. A null choice omits the setting on edit. */
internal fun visibilityLabel(value: Int?) = when (value) {
    0 -> i18n("所有人")
    1 -> i18n("好友")
    2 -> i18n("指定讀者")
    3 -> i18n("僅自己")
    4 -> i18n("需要密碼")
    else -> i18n("未提供可見範圍")
}

@Composable
internal fun SpacePrivacy(
    editing: Boolean,
    original: Int?,
    choice: Int?,
    onSelect: (Int?) -> Unit,
    readers: String,
    onReaders: (String) -> Unit,
    password: String,
    onPassword: (String) -> Unit,
    enabled: Boolean,
) {
    SpaceChoice(
        title = i18n("可見範圍"),
        options = if (editing) listOf(null, 0, 1, 2, 3, 4) else listOf(0, 1, 2, 3, 4),
        selected = choice,
        enabled = enabled,
        label = {
            when {
                it != null -> visibilityLabel(it)
                editing -> i18n("保持原設定（{}）", visibilityLabel(original))
                else -> i18n("請選擇")
            }
        },
    ) {
        if (it != choice) onPassword("")
        onSelect(it)
    }
    when (choice) {
        2 -> {
            SpaceInput(i18n("讀者帳號，以空格或逗號分隔"), readers, enabled, onChange = onReaders)
            if (editing) Text(i18n("送出後會取代原有的讀者名單。"))
        }
        4 -> SpaceInput(i18n("新密碼（1 至 10 字）"), password, enabled, password = true, onChange = onPassword)
    }
}
