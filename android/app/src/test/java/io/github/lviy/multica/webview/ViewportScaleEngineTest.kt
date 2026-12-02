package io.github.lviy.multica.webview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportScaleEngineTest {

    @Test
    fun `landscape default 1280px computes exact proportional scale`() {
        val spec = ViewportScaleEngine.compute(
            webViewWidthDp = 800f,
            logicalWidthPx = ViewportScaleEngine.DEFAULT_LANDSCAPE_LOGICAL_WIDTH,
            pinchZoomEnabled = true,
        )

        assertFalse(spec.isNative)
        assertEquals(1280, spec.logicalWidthPx)
        assertEquals(0.625f, spec.scale, 0.0001f)
        assertTrue(spec.viewportContent.contains("width=1280"))
        assertTrue(spec.viewportContent.contains("initial-scale=0.6250"))
        assertTrue(spec.viewportContent.contains("user-scalable=yes"))
        assertTrue(spec.viewportContent.contains("viewport-fit=cover"))
    }

    @Test
    fun `portrait width computes proportional scale with pinch zoom disabled`() {
        val spec = ViewportScaleEngine.compute(
            webViewWidthDp = 400f,
            logicalWidthPx = 960,
            pinchZoomEnabled = false,
        )

        assertFalse(spec.isNative)
        assertEquals(960, spec.logicalWidthPx)
        assertEquals(400f / 960f, spec.scale, 0.0005f)
        assertEquals(spec.scale, spec.maxScale, 0.0001f)
        assertTrue(spec.viewportContent.contains("user-scalable=no"))
    }

    @Test
    fun `native mode uses device-width and scale 1`() {
        val spec = ViewportScaleEngine.compute(
            webViewWidthDp = 840f,
            logicalWidthPx = ViewportScaleEngine.NATIVE_LOGICAL_WIDTH,
            pinchZoomEnabled = true,
        )

        assertTrue(spec.isNative)
        assertEquals(0, spec.logicalWidthPx)
        assertEquals(1.0f, spec.scale, 0.0001f)
        assertTrue(spec.viewportContent.contains("width=device-width"))
        assertTrue(spec.viewportContent.contains("initial-scale=1.0"))
        assertTrue(spec.viewportContent.contains("viewport-fit=cover"))
    }

    @Test
    fun `invalid or non-positive webViewWidthDp safely falls back to native`() {
        val zeroSpec = ViewportScaleEngine.compute(0f, 1280, true)
        val negSpec = ViewportScaleEngine.compute(-100f, 1280, false)
        val nanSpec = ViewportScaleEngine.compute(Float.NaN, 1280, true)

        assertTrue(zeroSpec.isNative)
        assertTrue(negSpec.isNative)
        assertTrue(nanSpec.isNative)
    }

    @Test
    fun `logical width and scale are clamped to safe boundaries`() {
        val tooSmallWidth = ViewportScaleEngine.compute(800f, 200, true)
        assertEquals(ViewportScaleEngine.MIN_LOGICAL_WIDTH, tooSmallWidth.logicalWidthPx)

        val tooLargeWidth = ViewportScaleEngine.compute(800f, 5000, true)
        assertEquals(ViewportScaleEngine.MAX_LOGICAL_WIDTH, tooLargeWidth.logicalWidthPx)

        val extremeNarrow = ViewportScaleEngine.compute(100f, 1920, true)
        assertEquals(0.25f, extremeNarrow.scale, 0.0001f)
    }

    @Test
    fun `injection script includes MutationObserver guard and resize dispatch`() {
        val spec = ViewportScaleEngine.compute(800f, 1280, true)
        val js = ViewportScaleEngine.buildInjectionScript(spec)

        assertTrue(js.contains("MutationObserver"))
        assertTrue(js.contains("new Event('resize')"))
        assertTrue(js.contains("meta[name=\"viewport\"]"))
        assertTrue(js.contains("width=1280"))
    }

    @Test
    fun `escapeJsSingleQuoted safely escapes quotes slashes and newlines`() {
        val escaped = ViewportScaleEngine.escapeJsSingleQuoted("a'b\\c\nd\re")
        assertEquals("a\\'b\\\\c\\nd\\re", escaped)
    }
}
