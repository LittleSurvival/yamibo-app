package me.thenano.yamibo.yamibo_app.thread.reader.components.manga

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import me.thenano.yamibo.yamibo_app.i18n.i18n
import me.thenano.yamibo.yamibo_app.thread.image.ImageViewer

/** The reading direction determines physical page order independently of the app locale. */
@Composable
internal fun MangaPageImages(
    images: List<String>,
    pages: IntRange,
    isRtl: Boolean,
    imageZoom: (() -> Float)?,
    showLoadingPlaceholder: Boolean,
    onSuccess: (String) -> Unit,
    onError: (String) -> Unit,
) {
    val reverse = (LocalLayoutDirection.current == LayoutDirection.Rtl) != isRtl
    Row(Modifier.fillMaxSize()) {
        for (index in if (reverse) pages.reversed() else pages) {
            val url = images[index]
            val alignment = when {
                pages.first == pages.last -> Alignment.Center
                (index == pages.first) == isRtl -> AbsoluteAlignment.CenterLeft
                else -> AbsoluteAlignment.CenterRight
            }
            key(index, url) {
                ImageViewer(
                    url = url,
                    imageZoom = imageZoom,
                    onSuccess = { onSuccess(url) },
                    onError = { _, _ -> onError(url) },
                    contentDescription = i18n("第{}頁", index + 1),
                    contentScale = ContentScale.Fit,
                    fitAlignment = alignment,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    fillContainer = true,
                    enableContextMenu = false,
                    isDarkTheme = true,
                    enableCrossfade = false,
                    showLoadingPlaceholder = showLoadingPlaceholder,
                    reuseCachedPainterWhileLoading = true,
                )
            }
        }
    }
}
