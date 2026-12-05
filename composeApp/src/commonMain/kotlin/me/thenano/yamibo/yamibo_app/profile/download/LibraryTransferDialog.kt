package me.thenano.yamibo.yamibo_app.profile.download

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import YamiboIcons
import me.thenano.yamibo.yamibo_app.components.navigation.YamiboTopBarIconAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.repository.DownloadRepository
import me.thenano.yamibo.yamibo_app.repository.download.DownloadLibraryExport

@Composable
internal fun LibraryTransferMenu(repository: DownloadRepository, enabled: Boolean, onImported: () -> Unit) {
    val colors = YamiboTheme.colors
    var expanded by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf(false) }
    val label = i18n("更多操作")
    Box {
        if (enabled) YamiboTopBarIconAction(YamiboIcons.ThreeDots, label, { expanded = true })
        DropdownMenu(expanded, { expanded = false }, containerColor = colors.creamSurface) {
            DropdownMenuItem(text = { Text(i18n("搬移下載庫"), color = colors.textOnSurface) },
                onClick = { expanded = false; open = true })
        }
    }
    if (open) LibraryTransferDialog(repository, onImported) { open = false }
}

private enum class TransferStep { Choose, Export, Import, Done }

@Composable
private fun LibraryTransferDialog(repository: DownloadRepository, onImported: () -> Unit, close: () -> Unit) {
    val colors = YamiboTheme.colors
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    var step by remember { mutableStateOf(TransferStep.Choose) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var result by remember { mutableStateOf<String?>(null) }
    var exported by remember { mutableStateOf<DownloadLibraryExport?>(null) }
    var folder by remember { mutableStateOf<Pair<String, String>?>(null) }
    var code by remember { mutableStateOf("") }
    var copied by remember { mutableStateOf(false) }

    fun attempt(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = transferError(e.message)
            } finally {
                busy = false
            }
        }
    }
    val picker = rememberLibraryFolderPicker { uri, label ->
        folder = uri to label
        error = null
        result = null
    }

    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        containerColor = colors.creamSurface,
        titleContentColor = colors.textOnSurface,
        textContentColor = colors.textOnSurface,
        title = { Text(when (step) {
            TransferStep.Export -> i18n("匯出下載庫")
            TransferStep.Import -> i18n("匯入下載庫")
            else -> i18n("搬移下載庫")
        }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when (step) {
                    TransferStep.Choose -> {
                        Text(i18n("在舊裝置匯出資料夾並保存復原碼，再將資料夾傳到新裝置，以同一帳號匯入。"))
                        YamiboActionChip(i18n("匯出下載庫"), {
                            attempt {
                                exported = withContext(Dispatchers.Default) { repository.exportDownloadLibrary() }
                                step = TransferStep.Export
                            }
                        }, enabled = !busy)
                        YamiboActionChip(i18n("匯入下載庫"), { error = null; step = TransferStep.Import }, enabled = !busy)
                    }
                    TransferStep.Export -> exported?.let { library ->
                        Text(i18n("下載庫位置"))
                        Text(library.location ?: i18n("應用程式內部儲存空間"))
                        Text(i18n("舊版下載會在匯出時轉換，無法確認帳號的內容會留在原裝置。"))
                        Text(i18n("復原碼"))
                        Text(library.recoveryCode)
                        YamiboActionChip(if (copied) i18n("已複製復原碼") else i18n("複製復原碼"), {
                            attempt { clipboard.setText(AnnotatedString(library.recoveryCode)); copied = true }
                        }, enabled = !busy)
                        Text(i18n("請將復原碼與資料夾分開保存，避免他人取得。"))
                    }
                    TransferStep.Import -> {
                        Text(i18n("請登入原帳號，選擇搬來的下載庫資料夾並輸入復原碼。"))
                        OutlinedTextField(
                            value = code, onValueChange = { code = it; error = null }, readOnly = busy,
                            label = { Text(i18n("復原碼"), color = colors.textOnSurface) },
                            maxLines = 3,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = colors.creamSurface, unfocusedContainerColor = colors.creamSurface,
                                focusedTextColor = colors.textOnSurface, unfocusedTextColor = colors.textOnSurface,
                                focusedBorderColor = colors.brownPrimary, unfocusedBorderColor = colors.textOnSurface,
                                cursorColor = colors.brownPrimary,
                            ),
                        )
                    }
                    TransferStep.Done -> Unit
                }
                if (step == TransferStep.Import || step == TransferStep.Export) {
                    YamiboActionChip(if (step == TransferStep.Export) i18n("選擇匯出位置") else i18n("選擇下載庫資料夾"),
                        { attempt { picker() } }, enabled = !busy)
                    folder?.let { Text(it.second) }
                }
                result?.let { Text(it) }
                error?.let { Text(it, color = colors.redAccent) }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.brownPrimary, trackColor = colors.brownPrimary.copy(alpha = .15f))
            }
        },
        dismissButton = { YamiboActionChip(i18n("關閉"), close, enabled = !busy) },
        confirmButton = {
            if (step == TransferStep.Import || step == TransferStep.Export && result == null) {
                val importing = step == TransferStep.Import
                YamiboActionChip(if (importing) i18n("匯入下載庫") else i18n("匯出下載庫"), {
                    val path = folder?.first ?: return@YamiboActionChip
                    attempt {
                        if (importing) {
                            val count = withContext(Dispatchers.Default) { repository.importDownloadLibrary(path, code.trim()) }
                            code = ""
                            step = TransferStep.Done
                            result = i18n("已匯入 {} 項", count)
                            onImported()
                        } else {
                            val count = withContext(Dispatchers.Default) { repository.copyDownloadLibrary(path) }
                            result = i18n("已匯出 {} 項", count)
                        }
                    }
                }, enabled = !busy && folder != null && (!importing || code.isNotBlank()))
            }
        },
    )
}

private fun transferError(message: String?): String = when (message) {
    "書庫驗證失敗，請確認登入帳號、資料夾與復原碼" -> i18n("書庫驗證失敗，請確認登入帳號、資料夾與復原碼")
    "復原碼格式錯誤" -> i18n("復原碼格式錯誤")
    "找不到符合復原碼的書庫" -> i18n("找不到符合復原碼的書庫")
    "目標已有書庫，請選擇其他資料夾" -> i18n("目標已有書庫，請選擇其他資料夾")
    "舊主題與書庫衝突" -> i18n("舊主題與書庫衝突")
    else -> message?.takeIf { it.isNotBlank() }?.let { i18n(it) } ?: i18n("搬移失敗，請重試")
}
