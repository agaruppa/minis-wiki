package io.github.agaruppa.miniswiki

import io.github.agaruppa.miniswiki.ui.zoom.ImageZoom
import io.github.agaruppa.miniswiki.ui.zoom.ZoomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinisWikiZoomTest {

    @Test
    fun sampleSize_previewKeepsSmallPagesUntouched() {
        // страница кровельного PDF 935×1210 — превью декодируется в оригинале
        assertEquals(1, ImageZoom.sampleSize(935, 1210, ImageZoom.PREVIEW_MAX_SIDE))
        assertEquals(1, ImageZoom.sampleSize(1600, 1200, ImageZoom.PREVIEW_MAX_SIDE))
        // большая картинка уменьшается вдвое, пока большая сторона остаётся >= maxSide
        assertEquals(2, ImageZoom.sampleSize(4000, 3000, ImageZoom.PREVIEW_MAX_SIDE))
        assertEquals(2, ImageZoom.sampleSize(3200, 3200, ImageZoom.PREVIEW_MAX_SIDE))
        assertEquals(4, ImageZoom.sampleSize(8000, 8000, ImageZoom.PREVIEW_MAX_SIDE))
    }

    @Test
    fun sampleSize_zoomCeiling4096() {
        assertEquals(1, ImageZoom.sampleSize(935, 1210, ImageZoom.ZOOM_MAX_SIDE))
        assertEquals(1, ImageZoom.sampleSize(3000, 2000, ImageZoom.ZOOM_MAX_SIDE))
        assertEquals(2, ImageZoom.sampleSize(9000, 6000, ImageZoom.ZOOM_MAX_SIDE))
        // мусорные размеры не роняют расчёт
        assertEquals(1, ImageZoom.sampleSize(0, 0, ImageZoom.PREVIEW_MAX_SIDE))
        assertEquals(1, ImageZoom.sampleSize(-5, 100, ImageZoom.PREVIEW_MAX_SIDE))
        assertEquals(1, ImageZoom.sampleSize(100, 100, 0))
    }

    @Test
    fun shouldReusePreview_onlyWhenPreviewIsFullResolution() {
        assertTrue(ImageZoom.shouldReusePreview(1, 935, 1210, 935, 1210))
        assertFalse(ImageZoom.shouldReusePreview(2, 935, 1210, 1870, 2420))
        assertFalse(ImageZoom.shouldReusePreview(1, 800, 1000, 935, 1210))
        assertFalse(ImageZoom.shouldReusePreview(1, 0, 0, 935, 1210))
    }

    @Test
    fun fitSize_fitsInsideViewportKeepingAspect() {
        val (w, h) = ImageZoom.fitSize(935, 1210, 1000f, 2000f)
        assertEquals(1000f, w, 0.01f)
        assertEquals(1000f * 1210f / 935f, h, 0.01f)
        // высота — ограничивающая сторона
        val (w2, h2) = ImageZoom.fitSize(1000, 2000, 1200f, 1000f)
        assertEquals(1000f, h2, 0.01f)
        assertEquals(500f, w2, 0.01f)
    }

    @Test
    fun clampScale_limitsToOneToFive() {
        assertEquals(1f, ImageZoom.clampScale(0.3f), 0f)
        assertEquals(5f, ImageZoom.clampScale(12f), 0f)
        assertEquals(2.5f, ImageZoom.clampScale(2.5f), 0f)
        assertEquals(1f, ImageZoom.clampScale(Float.NaN), 0f)
    }

    @Test
    fun maxOffset_zeroAtScaleOneAndHalfOverflowWhenZoomed() {
        assertEquals(0f, ImageZoom.maxOffset(1000f, 1080f, 1f), 0.001f)
        assertEquals(460f, ImageZoom.maxOffset(1000f, 1080f, 2f), 0.001f)
        assertEquals(0f, ImageZoom.maxOffset(1000f, 1000f, 1f), 0.001f)
    }

    @Test
    fun transform_pinchAtCenterKeepsImageCentered() {
        val next = ImageZoom.transform(
            state = ZoomState(),
            zoomChange = 2f,
            panX = 0f,
            panY = 0f,
            centroidX = 0f,
            centroidY = 0f,
            contentW = 1000f,
            contentH = 1000f,
            viewportW = 1000f,
            viewportH = 1000f,
        )
        assertEquals(2f, next.scale, 0.001f)
        assertEquals(0f, next.offsetX, 0.001f)
        assertEquals(0f, next.offsetY, 0.001f)
    }

    @Test
    fun transform_zoomAroundPointMovesOffset() {
        val next = ImageZoom.transform(
            state = ZoomState(),
            zoomChange = 2f,
            panX = 0f,
            panY = 0f,
            centroidX = 100f,
            centroidY = 0f,
            contentW = 1000f,
            contentH = 1000f,
            viewportW = 1000f,
            viewportH = 1000f,
        )
        // offset' = c*(1-k) = 100*(1-2) = -100
        assertEquals(-100f, next.offsetX, 0.001f)
        assertEquals(0f, next.offsetY, 0.001f)
    }

    @Test
    fun transform_scaleIsClampedAndOffsetsClamped() {
        val next = ImageZoom.transform(
            state = ZoomState(scale = 4f, offsetX = 0f, offsetY = 0f),
            zoomChange = 10f,
            panX = 5000f,
            panY = -5000f,
            centroidX = 0f,
            centroidY = 0f,
            contentW = 1000f,
            contentH = 1000f,
            viewportW = 1000f,
            viewportH = 1000f,
        )
        assertEquals(ImageZoom.MAX_SCALE, next.scale, 0.001f)
        // (1000*5 - 1000)/2 = 2000
        assertEquals(2000f, next.offsetX, 0.001f)
        assertEquals(-2000f, next.offsetY, 0.001f)
    }

    @Test
    fun pan_doesNothingAtScaleOneAndClampsWhenZoomed() {
        val atOne = ImageZoom.pan(ZoomState(), 300f, 200f, 1000f, 1000f, 1000f, 1000f)
        assertEquals(0f, atOne.offsetX, 0.001f)
        assertEquals(0f, atOne.offsetY, 0.001f)

        val zoomed = ImageZoom.pan(ZoomState(scale = 2f), 9000f, -9000f, 1000f, 1000f, 1000f, 1000f)
        assertEquals(500f, zoomed.offsetX, 0.001f)
        assertEquals(-500f, zoomed.offsetY, 0.001f)
    }

    @Test
    fun doubleTap_zoomsThenResets() {
        val zoomed = ImageZoom.doubleTap(ZoomState(), 0f, 0f, 1000f, 1000f, 1000f, 1000f)
        assertEquals(ImageZoom.DOUBLE_TAP_SCALE, zoomed.scale, 0.001f)
        assertTrue(ImageZoom.isZoomed(zoomed))

        val reset = ImageZoom.doubleTap(zoomed, 0f, 0f, 1000f, 1000f, 1000f, 1000f)
        assertEquals(1f, reset.scale, 0.001f)
        assertEquals(0f, reset.offsetX, 0.001f)
        assertEquals(0f, reset.offsetY, 0.001f)
        assertFalse(ImageZoom.isZoomed(reset))
    }

    @Test
    fun pageDirection_swipeLeftGoesForward() {
        assertEquals(1, ImageZoom.pageDirection(-120f, 72f))
        assertEquals(-1, ImageZoom.pageDirection(120f, 72f))
        assertEquals(0, ImageZoom.pageDirection(40f, 72f))
        assertEquals(0, ImageZoom.pageDirection(-71.9f, 72f))
        assertEquals(0, ImageZoom.pageDirection(-500f, 0f))
    }
}
