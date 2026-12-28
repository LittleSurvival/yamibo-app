package me.thenano.yamibo.yamibo_app.profile.settings.bound

import me.thenano.yamibo.yamibo_app.components.theme.ensureContrastOn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.thenano.yamibo.yamibo_app.LocalMangaReaderSettingsRepository
import me.thenano.yamibo.yamibo_app.LocalNovelReaderSettingsRepository
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.util.state

@Composable
fun MangaReverseTouchZonesSetting(
    dark: Boolean = false,
    onValueChanged: () -> Unit = {},
) {
    val repository = LocalMangaReaderSettingsRepository.current
    val enabled = repository.reverseTouchZones.state()
    ReaderToggleSetting(
        enabled = enabled,
        dark = dark,
        onEnabledChange = {
            repository.reverseTouchZones.setValue(it)
            onValueChanged()
        },
    )
}

@Composable
fun ThreadReaderReverseTouchZonesSetting() {
    val repository = LocalNovelReaderSettingsRepository.current
    val enabled = repository.threadReverseTouchZones.state()
    ReaderToggleSetting(
        enabled = enabled,
        dark = false,
        onEnabledChange = { repository.threadReverseTouchZones.setValue(it) },
    )
}

@Composable
internal fun MangaFirstPageAloneSetting(dark: Boolean = false) {
    val setting = LocalMangaReaderSettingsRepository.current.firstPageAlone
    ReaderToggleSetting(
        enabled = setting.state(), dark = dark, label = i18n("第一頁單獨顯示"),
        onEnabledChange = { setting.setValue(it) },
    )
}

@Composable
internal fun MangaChapterSeparatorsSetting(dark: Boolean = false) {
    val setting = LocalMangaReaderSettingsRepository.current.chapterSeparators
    ReaderToggleSetting(
        enabled = setting.state(), dark = dark, label = i18n("顯示章節分隔頁"),
        onEnabledChange = { setting.setValue(it) },
    )
}

@Composable
private fun ReaderToggleSetting(
    enabled: Boolean,
    dark: Boolean,
    label: String = i18n("反轉觸控區域"),
    onEnabledChange: (Boolean) -> Unit,
) {
    val colors = YamiboTheme.colors
    val accent = if (dark) colors.brownPrimary.ensureContrastOn(colors.brownDeep, 4.5) else colors.brownPrimary
    val textColor = if (dark) Color.White.copy(alpha = 0.8f) else colors.textDark

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = enabled,
                role = Role.Switch,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onValueChange = onEnabledChange,
            )
            .padding(vertical = 12.dp, horizontal = if (dark) 0.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = if (dark) 13.sp else 16.sp,
            modifier = Modifier.weight(1f),
        )
        Switch(
            checked = enabled,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = if (dark) accent else colors.brownDeep,
                checkedTrackColor = accent.copy(alpha = 0.5f),
                uncheckedThumbColor = if (dark) Color.White.copy(alpha = 0.65f) else colors.textDark.copy(alpha = 0.5f),
                uncheckedTrackColor = if (dark) Color.White.copy(alpha = 0.2f) else colors.brownLight.copy(alpha = 0.3f),
            ),
        )
    }
}
