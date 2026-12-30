package me.thenano.yamibo.yamibo_app.userspace.components

import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Image
import org.jetbrains.skia.impl.use

internal actual fun avatarDimensions(bytes: ByteArray): IntSize? = try {
    Image.makeFromEncoded(bytes).use { image -> IntSize(image.width, image.height) }
} catch (_: Exception) {
    null
}
