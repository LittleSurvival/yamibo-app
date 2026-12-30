package me.thenano.yamibo.yamibo_app.userspace.components

import android.graphics.BitmapFactory
import androidx.compose.ui.unit.IntSize

internal actual fun avatarDimensions(bytes: ByteArray): IntSize? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    return if (options.outWidth > 0 && options.outHeight > 0) IntSize(options.outWidth, options.outHeight) else null
}
