package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.littlesurvival.core.YamiboResult
import io.github.littlesurvival.dto.payload.AvatarCrop
import io.github.littlesurvival.dto.payload.AvatarUploadPayload
import io.github.littlesurvival.dto.payload.UploadFile
import io.github.littlesurvival.dto.response.AvatarFormResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.thenano.yamibo.yamibo_app.LocalAppFeedbackController
import me.thenano.yamibo.yamibo_app.LocalAuthRepository
import me.thenano.yamibo.yamibo_app.LocalForumErrorMessageResolver
import me.thenano.yamibo.yamibo_app.LocalUserSpaceRepository
import me.thenano.yamibo.yamibo_app.components.controls.YamiboActionChip
import me.thenano.yamibo.yamibo_app.components.controls.YamiboPrimaryButton
import me.thenano.yamibo.yamibo_app.components.feedback.YamiboLoadingContent
import me.thenano.yamibo.yamibo_app.components.input.YamiboTextField
import me.thenano.yamibo.yamibo_app.components.input.afterKeyboardDismiss
import me.thenano.yamibo.yamibo_app.components.input.rememberUploadBytesPicker
import me.thenano.yamibo.yamibo_app.components.theme.YamiboTheme
import me.thenano.yamibo.yamibo_app.components.user.UserAvatar
import me.thenano.yamibo.yamibo_app.i18n.i18n

internal expect fun avatarDimensions(bytes: ByteArray): IntSize?

private fun ByteArray.avatarFormat(): String? {
    fun starts(vararg header: Int) = size >= header.size && header.indices.all { (get(it).toInt() and 255) == header[it] }
    return when {
        starts(255, 216, 255) -> "jpeg"
        starts(137, 80, 78, 71, 13, 10, 26, 10) -> "png"
        starts(71, 73, 70, 56) -> "gif"
        starts(66, 77) -> "bmp"
        starts(82, 73, 70, 70) && size >= 12 && decodeToString(8, 12) == "WEBP" -> "webp"
        else -> null
    }
}

@Composable
internal fun AvatarEditorDialog(onDismiss: () -> Unit, onSaved: () -> Unit) {
    val colors = YamiboTheme.colors
    val repository = LocalUserSpaceRepository.current
    val auth = LocalAuthRepository.current
    val errors = LocalForumErrorMessageResolver.current
    val feedback = LocalAppFeedbackController.current
    val scope = rememberCoroutineScope()
    var attempt by remember { mutableIntStateOf(0) }
    var form by remember(attempt) { mutableStateOf<AvatarFormResponse?>(null) }
    var busy by remember { mutableStateOf(false) }
    var changed by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var bytes by remember { mutableStateOf<ByteArray?>(null) }
    var name by remember { mutableStateOf("") }
    var dimensions by remember { mutableStateOf(IntSize.Zero) }
    var cropping by remember(bytes) { mutableStateOf(false) }
    val cropText = remember(bytes) { mutableStateListOf("", "", "", "") }
    val crop = if (cropping) cropText.avatarCrop(dimensions) else null

    LaunchedEffect(attempt) {
        when (val result = repository.fetchAvatarForm()) {
            is YamiboResult.Success -> form = result.value
            else -> error = i18n(errors.resolve(result))
        }
    }
    val pick = rememberUploadBytesPicker(imagesOnly = true, maxBytes = form?.maxUploadSize) { filename, data ->
        val current = form ?: return@rememberUploadBytesPicker
        val format = data.avatarFormat()
        bytes = null
        removing = false
        busy = true
        scope.launch {
            try {
                val size = withContext(Dispatchers.Default) { avatarDimensions(data) }
                error = when {
                    data.size > current.maxUploadSize -> i18n("檔案超過頭像大小限制。")
                    size == null || format == null || current.formats.none {
                        val allowed = it.lowercase().substringAfterLast('/')
                        allowed == format || (allowed == "jpg" && format == "jpeg")
                    } -> i18n("不支援此圖片格式。")
                    size.width.toLong() * size.height > current.maxPixels -> i18n("圖片超過頭像像素限制。")
                    else -> {
                        dimensions = size
                        bytes = data
                        name = filename
                        null
                    }
                }
            } finally {
                busy = false
            }
        }
    }

    fun close() {
        if (!busy) {
            if (changed) onSaved() else onDismiss()
        }
    }

    fun save() {
        val current = form ?: return
        if (busy || (!removing && (bytes == null || (cropping && crop == null)))) return
        busy = true
        error = null
        scope.launch {
            try {
                val result = if (removing) repository.deleteAvatar(current.formHash) else {
                    val file = UploadFile(name, requireNotNull(bytes))
                    repository.uploadAvatar(AvatarUploadPayload(current.formHash, file, crop))
                }
                when (result) {
                    is YamiboResult.Success -> {
                        val receipt = result.value
                        form = current.copy(
                            avatarStatus = receipt.avatarStatus,
                            avatarUrl = receipt.avatarUrl,
                            avatars = receipt.avatars,
                        )
                        bytes = null
                        changed = true
                        feedback.post(if (removing) i18n("已移除頭像") else i18n("已更換頭像"))
                        auth.fetchStatus()
                    }
                    else -> {
                        error = i18n(errors.resolve(result))
                        if (result is YamiboResult.Failure || (result is YamiboResult.ApiFailure && result.statusCode >= 500)) {
                            // The remote operation may have succeeded. Re-read the form before another action.
                            error = i18n("無法確認結果，請檢查重新載入的頭像。")
                            bytes = null
                            changed = true
                            attempt++
                        }
                    }
                }
            } finally {
                removing = false
                busy = false
            }
        }
    }

    AlertDialog(
        onDismissRequest = ::close,
        containerColor = colors.creamSurface,
        titleContentColor = colors.textStrong,
        textContentColor = colors.textOnSurface,
        title = { Text(i18n("更換頭像")) },
        dismissButton = { YamiboActionChip(i18n("關閉"), ::close, enabled = !busy) },
        confirmButton = {
            if (removing || bytes != null) YamiboPrimaryButton(
                if (removing) i18n("確認移除") else i18n("上傳頭像"),
                i18n("處理中..."), removing || !cropping || crop != null, busy, afterKeyboardDismiss { save() },
            )
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                error?.let { Text(it, color = colors.redAccent) }
                val current = form
                if (current == null) {
                    if (error == null) YamiboLoadingContent(Modifier.size(44.dp))
                    else YamiboActionChip(i18n("重試"), { error = null; attempt++ })
                    return@Column
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    UserAvatar(current.avatars.big, size = 80)
                    UserAvatar(current.avatars.middle, size = 48)
                    UserAvatar(current.avatars.small, size = 28)
                }
                if (removing) {
                    Text(i18n("將移除目前的大、中、小頭像，確定繼續？"))
                    YamiboActionChip(i18n("取消"), { removing = false }, enabled = !busy)
                } else {
                    Text(current.formats.joinToString(" · ") { it.uppercase() }, color = colors.textDark, fontSize = 12.sp)
                    Text(i18n("上限 {} bytes，{} 像素", current.maxUploadSize, current.maxPixels), fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        YamiboActionChip(i18n("選擇圖片"), pick, enabled = !busy)
                        if (current.avatarStatus == 1) {
                            YamiboActionChip(i18n("移除頭像"), { removing = true }, enabled = !busy)
                        }
                    }
                    bytes?.let { source ->
                        AvatarPreview(source, dimensions, crop)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            YamiboActionChip(i18n("整張圖片"), { cropping = false }, selected = !cropping, enabled = !busy)
                            YamiboActionChip(i18n("裁切"), {
                                val side = minOf(dimensions.width, dimensions.height)
                                cropText[0] = ((dimensions.width - side) / 2).toString()
                                cropText[1] = ((dimensions.height - side) / 2).toString()
                                cropText[2] = side.toString()
                                cropText[3] = side.toString()
                                cropping = true
                            }, selected = cropping, enabled = !busy)
                        }
                        if (cropping) {
                            Text(i18n("由原圖左上角起算，單位為像素。"), fontSize = 12.sp)
                            listOf(listOf("X", "Y"), listOf(i18n("寬度"), i18n("高度"))).forEachIndexed { row, labels ->
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    labels.forEachIndexed { index, label ->
                                        val key = row * 2 + index
                                        YamiboTextField(
                                            cropText[key],
                                            { if (it.length <= 8 && it.all(Char::isDigit)) cropText[key] = it },
                                            label,
                                            Modifier.weight(1f),
                                            enabled = !busy, isError = crop == null,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        )
                                    }
                                }
                            }
                            if (crop == null) Text(i18n("請輸入有效的裁切範圍。"), color = colors.redAccent)
                        }
                    }
                }
            }
        },
    )
}

internal fun List<String>.avatarCrop(source: IntSize): AvatarCrop? {
    if (size != 4) return null
    val (x, y, width, height) = map { it.toIntOrNull()?.takeIf { n -> n <= 99_999_999 } ?: return null }
    if (x < 0 || y < 0 || width < 1 || height < 1 || x > source.width - width || y > source.height - height) return null
    return AvatarCrop(x, y, width, height)
}

@Composable
private fun AvatarPreview(bytes: ByteArray, source: IntSize, crop: AvatarCrop?) {
    val colors = YamiboTheme.colors
    Text("${source.width} × ${source.height} px", color = colors.textDark, fontSize = 12.sp)
    Box(Modifier.fillMaxWidth().height(180.dp)) {
        AsyncImage(model = bytes, contentDescription = i18n("預覽"), modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        if (crop != null) Canvas(Modifier.fillMaxSize()) {
            val scale = minOf(size.width / source.width, size.height / source.height)
            val x = (size.width - source.width * scale) / 2 + crop.x * scale
            val y = (size.height - source.height * scale) / 2 + crop.y * scale
            val bounds = Size(crop.width * scale, crop.height * scale)
            drawRect(colors.textOnDeepHigh, Offset(x, y), bounds, style = Stroke(4.dp.toPx()))
            drawRect(colors.brownDeep, Offset(x, y), bounds, style = Stroke(2.dp.toPx()))
        }
    }
}
