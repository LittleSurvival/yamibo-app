package me.thenano.yamibo.yamibo_app.thread.image

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VisibleImageTest {
    val preview = IntSize(3072, 2206)
    val full = IntSize(6448, 4630)
    val window = IntSize(1080, 2400)

    fun visible(x: Int, y: Int, zoom: Float) =
        visibleImageRegion(
            IntRect(x, y, x + 1080, y + 2400),
            window,
            zoom,
            preview,
            ContentScale.Fit,
        )

    @Test
    fun noOversamplingOrOffscreenDecode() {
        assertNull(visible(0, 0, 1f))
        assertNull(visible(-540, -1200, 2f))
        assertNull(visible(-540, -10000, 5f))
        assertNull(visible(-5500, -1200, 5f))
        assertNull(visibleImageRegion(IntRect.Zero, window, 5f, preview, ContentScale.Fit))
    }

    @Test
    fun centeredMap() {
        val bounds = assertNotNull(visible(-2160, -4800, 5f))
        assertEquals(0.4f, bounds.left, 0.0001f)
        assertEquals(0.6f, bounds.right, 0.0001f)
        assertEquals(0.5f, bounds.center.y, 0.0001f)
        val crop = assertNotNull(full.readerCrop(bounds, preview))
        assertEquals(1291, crop.width)
        assertEquals(0, crop.left % 2)
        assertEquals(0, crop.top % 2)
        assertTrue(crop.height in 2864..2870)
        assertTrue(crop.center.x in 3223..3224)
        assertEquals(2315, crop.center.y)
    }

    @Test
    fun panAndStrip() {
        val left = assertNotNull(visible(0, -4800, 5f))
        val right = assertNotNull(visible(-4320, -4800, 5f))
        assertEquals(0f, left.left)
        assertEquals(1f, right.right)
        assertEquals(0, assertNotNull(full.readerCrop(left, preview)).left)
        assertEquals(6448, assertNotNull(full.readerCrop(right, preview)).right)
        val strip =
            assertNotNull(
                visibleImageRegion(
                    IntRect(-2160, 500, -1080, 1275),
                    window,
                    5f,
                    preview,
                    ContentScale.FillWidth,
                )
            )
        assertEquals(0f, strip.top, 0.0005f)
        assertTrue(strip.bottom in 0.48f..0.51f)
    }

    @Test
    fun bounded() {
        assertNull(full.readerCrop(Rect(0f, 0f, 1f, 1f), preview))
        assertNull(full.readerCrop(Rect(0f, 0f, .55f, .8f), preview))
        assertNull(full.readerCrop(Rect(.4f, .2f, .6f, .8f), IntSize(2206, 3072)))
        assertNull(preview.readerCrop(Rect(.4f, .2f, .6f, .8f), preview))
        assertNull(full.readerCrop(Rect(0f, 1f, 1f, 1f), preview))
    }

    @Test
    fun longStripCanExceedThePreviewBeforePinching() {
        val strip = IntSize(768, 3072)
        val area =
            assertNotNull(
                visibleImageRegion(
                    IntRect(0, -1100, 1080, 3220),
                    window,
                    1f,
                    strip,
                    ContentScale.FillWidth,
                )
            )
        assertEquals(0f, area.left)
        assertEquals(1f, area.right)
        assertEquals(1100f / 4320, area.top, 0.0001f)
        assertNotNull(IntSize(1440, 5760).readerCrop(area, strip))
    }
}
