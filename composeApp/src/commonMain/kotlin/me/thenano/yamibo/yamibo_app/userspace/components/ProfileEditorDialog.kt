package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.model.ProfileEditorGroup
import io.github.littlesurvival.dto.model.ProfileFieldValue
import io.github.littlesurvival.dto.model.ProfilePrivacy
import io.github.littlesurvival.dto.model.ProfileSection
import io.github.littlesurvival.dto.response.ProfileFormResponse
import io.github.littlesurvival.dto.value.ProfileFieldId
import kotlinx.coroutines.launch
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.userspace.profileChanges

@Composable
internal fun ProfileEditorDialog(
    initialSection: ProfileSection?,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
) {
    val repository = LocalUserSpaceRepository.current
    val auth = LocalAuthRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val feedback = LocalAppFeedbackController.current
    val colors = YamiboTheme.colors
    val scope = rememberCoroutineScope()
    var groups by remember { mutableStateOf(emptyList<ProfileEditorGroup>()) }
    var section by remember { mutableStateOf(initialSection) }
    var retry by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var form by remember(section, retry) { mutableStateOf<ProfileFormResponse?>(null) }
    var error by remember(section, retry) { mutableStateOf<String?>(null) }
    val values = remember(form) { mutableStateMapOf<ProfileFieldId, ProfileFieldValue>() }
    val privacy = remember(form) { mutableStateMapOf<ProfileFieldId, ProfilePrivacy>() }
    var signature by remember(form) { mutableStateOf(form?.signatureRaw) }
    var status by remember(form) { mutableStateOf(form?.customStatus) }
    val changed = values.isNotEmpty() || privacy.isNotEmpty() || signature != form?.signatureRaw || status != form?.customStatus

    LaunchedEffect(section, retry) {
        when (val result = repository.fetchProfileForm(section)) {
            is YamiboResult.Success -> {
                if (section == null || groups.isEmpty()) groups = result.value.groups
                form = result.value
            }
            else -> error = i18n(errors.resolve(result))
        }
    }

    fun save() {
        val current = form ?: return
        if (busy || !changed) return
        val payload = try {
            current.profileChanges(values, privacy, signature, status)
        } catch (_: IllegalArgumentException) {
            error = i18n("請檢查必填欄位、日期及文字格式。")
            return
        } ?: return
        busy = true
        error = null
        scope.launch {
            try {
                when (val result = repository.updateProfile(payload, section)) {
                    is YamiboResult.Success -> {
                        val receipt = result.value
                        val message = if (receipt.pending.isEmpty()) i18n("已更新個人資料")
                        else i18n("已更新 {} 項，另有 {} 項待審核", receipt.updated.size, receipt.pending.size)
                        feedback.post(message)
                        auth.fetchStatus()
                        onSaved()
                    }
                    else -> error = i18n(errors.resolve(result))
                }
            } finally {
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textOnSurface,
        title = { Text(i18n("編輯個人資料")) },
        confirmButton = {
            YamiboPrimaryButton(i18n("儲存"), i18n("處理中..."), changed, busy, afterKeyboardDismiss { save() })
        },
        dismissButton = { YamiboActionChip(i18n("取消"), onDismiss, enabled = !busy) },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (groups.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        YamiboActionChip(i18n("全部"), { section = null }, section == null, !busy && !changed)
                        groups.forEach { group ->
                            YamiboActionChip(group.title, { section = group.section }, section == group.section, !busy && !changed)
                        }
                    }
                    if (changed) Text(i18n("請先儲存變更，再切換分組。"), color = colors.textDark, fontSize = 12.sp)
                }
                error?.let { Text(it, color = colors.redAccent) }
                val current = form
                if (current == null) {
                    if (error != null) YamiboActionChip(i18n("重試"), { retry++ })
                    else YamiboLoadingContent(Modifier.size(44.dp))
                } else {
                    Column(
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        current.groups.forEach { group ->
                            val fields = current.fields.filter { it.group == group.section }
                            val signatureOptions = current.signature?.takeIf { it.group == group.section }
                            if (fields.isNotEmpty() || signatureOptions != null) {
                                Text(group.title, color = colors.textStrong, fontWeight = FontWeight.Bold)
                            }
                            fields.forEach { field ->
                                key(field.id) {
                                    ProfileEditorField(
                                        field = field,
                                        value = values[field.id] ?: field.value,
                                        privacy = privacy[field.id] ?: field.privacy,
                                        busy = busy,
                                        onValue = {
                                            if (it == field.value) values.remove(field.id) else values[field.id] = it
                                        },
                                        onPrivacy = {
                                            if (it == field.privacy) privacy.remove(field.id) else privacy[field.id] = it
                                        },
                                    )
                                }
                            }
                            if (signatureOptions != null && current.signatureRaw != null) {
                                YamiboTextField(
                                    signature.orEmpty(), { signature = it }, i18n("個人簽名"),
                                    Modifier.fillMaxWidth(), enabled = !busy, singleLine = false, minLines = 3,
                                )
                                val hints = listOfNotNull(
                                    i18n("簽名長度限制 {}", signatureOptions.maxSize),
                                    if (signatureOptions.allowBbCode == true) "BBCode" else null,
                                    if (signatureOptions.allowImageCode == true) "[img]" else null,
                                )
                                Text(hints.joinToString(" · "), color = colors.textDark, fontSize = 12.sp)
                            }
                        }
                        if (current.customStatus != null) YamiboTextField(
                            status.orEmpty(), { status = it }, i18n("自定義頭銜"), Modifier.fillMaxWidth(), enabled = !busy,
                        )
                    }
                }
            }
        },
    )
}
