// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class SharedViewportTest {
    private val width = 1235
    private val height = 729
    private val fit = checkNotNull(CanvasFit.scale(width, height, 1920, 1080, toEdges = false))

    private fun projection(view: CanvasViewportTransform, mirrored: Boolean) = CanvasViewTransform().apply {
        update(width, height, view.panX, view.panY, view.zoom, fit, view.rotation, 1920, 1080, 1920, 1080, mirrored)
    }

    @Test fun zoomToolUsesDensityForTapSlopAndClampsDragRelativeToThePress() {
        val tool = CanvasZoomGesture()
        fun start() = tool.begin(100f, 100f, 2f, -50f, 20f, 1000L)
        fun update(x: Float, y: Float = 100f, time: Long = 1100L, up: Boolean = false) =
            tool.update(x, y, width, height, 2f, .02f, time, up)
        start()
        assertFalse(update(115f))
        assertTrue(update(115f, time = 1299L, up = true))
        assertEquals(2.5f, tool.zoom)
        assertFalse(update(100f, up = true))
        start()
        assertFalse(update(100f, time = 1300L, up = true))
        start()
        assertFalse(update(116f, up = true))
        start()
        tool.cancel()
        assertFalse(update(100f, up = true))
        start()
        assertTrue(update(100f, y = 416f))
        assertEquals(2f * kotlin.math.exp(1f), tool.zoom, .00001f)
        assertTrue(update(-216f))
        assertEquals(2f * kotlin.math.exp(-1f), tool.zoom, .00001f)
        assertTrue(update(-10000f))
        assertEquals(.02f, tool.zoom)
        assertTrue(update(10000f))
        assertEquals(128f, tool.zoom)
        assertFalse(update(10000f, up = true))
    }

    @Test fun zoomStaysUnderThePointerInRotatedAndMirroredViews() {
        val x = 433.25f
        val y = 273.75f
        for (mirror in listOf(false, true)) {
            val original = CanvasViewportTransform(1.7f, -37f, 132f, -42f)
            val point = FloatArray(2)
            projection(original, mirror).screenToDoc(x, y, point)
            val keys = ShortcutZoom()
            keys.point(x, y, width, height)
            val next = with(original) {
                assertNotNull(keys.step(zoom, rotation, panX, panY, width, height, 0L, increase = true, repeat = false))
            }
            projection(next, mirror).docToScreen(point[0], point[1], point)
            assertEquals(x, point[0], .001f)
            assertEquals(y, point[1], .001f)
        }
    }

    @Test fun batchedWheelTicksKeepTheSameZoomAndPivotAsSeparateTicks() {
        val start = CanvasViewportTransform(1f, 23f, 16f, -9f)
        fun scroll(sensitivity: Int, vararg events: Float): CanvasViewportTransform {
            val wheel = CanvasScrollZoom()
            return events.fold(start) { view, event ->
                wheel.step(view, event, sensitivity, 73f, 15f) ?: view
            }
        }
        for (sensitivity in listOf(25, 100, 200)) {
            for (direction in listOf(-1f, 1f)) {
                for (count in listOf(2, 6, 18)) {
                    val split = scroll(sensitivity, *FloatArray(count) { direction })
                    val batch = scroll(sensitivity, direction * count)
                    assertEquals(split.zoom, batch.zoom, .00001f)
                    assertEquals(split.panX, batch.panX, .001f)
                    assertEquals(split.panY, batch.panY, .001f)
                    assertEquals(start.rotation, batch.rotation)
                }
            }
        }
        assertEquals(scroll(100, -1f, -.25f).zoom, scroll(100, -1.25f).zoom)
        assertEquals(16f, scroll(200, -Float.MAX_VALUE).zoom)
        assertEquals(.1f, scroll(200, Float.MAX_VALUE).zoom)
    }

    @Test fun fractionalScrollAccumulatesBelowFloatPrecisionAndReversesAtTheBounds() {
        val wheel = CanvasScrollZoom()
        val start = CanvasViewportTransform(1f, 23f, 16f, -9f)
        var view = start
        fun scroll(delta: Float) {
            view = wheel.step(view, delta, 100, 73f, 15f) ?: view
        }
        repeat(100) { scroll(-1e-8f) }
        assertTrue(view.zoom > start.zoom)
        repeat(100) { scroll(1e-8f) }
        assertEquals(start.zoom, view.zoom)
        repeat(100) { scroll(-1f) }
        assertEquals(16f, view.zoom)
        scroll(.01f)
        assertTrue(view.zoom < 16f)
        repeat(100) { scroll(1f) }
        assertEquals(.1f, view.zoom)
        scroll(-.01f)
        assertTrue(view.zoom > .1f)
        assertNull(wheel.step(view, Float.NaN, 100, 73f, 15f))
        assertNull(start.rotateAround(Float.NaN, 0f, 0f))
    }

    @Test fun shortcutResetsAfterFocusLossOrAChangeOfCanvasBounds() {
        val keys = ShortcutZoom()
        keys.point(20f, 20f, width + 1, height)
        fun zoom(repeat: Boolean) = keys.step(1f, 0f, 0f, 0f, width, height, 0L, true, repeat)
        assertEquals(CanvasViewportTransform(1.2f, 0f, 0f, 0f), zoom(false))
        keys.reset()
        assertNull(zoom(true))
    }

    @Test fun quickRotationAndMirrorKeepTheSameDocumentPointAtTheCenter() {
        val original = CanvasViewportTransform(1.7f, 37f, -42f, 99f)
        val point = FloatArray(2)
        projection(original, false).screenToDoc(width / 2f, height / 2f, point)
        val rotated = with(original) {
            assertNotNull(CanvasViewportStep.ROTATE_CW.apply(zoom, rotation, panX, panY, locked = false))
        }
        val pan = FloatArray(2)
        viewFlipMirroredPan(rotated.panX, rotated.panY, rotated.rotation, true, false, pan)
        projection(rotated.copy(panX = pan[0], panY = pan[1]), true).docToScreen(point[0], point[1], point)
        assertEquals(width / 2f, point[0], .001f)
        assertEquals(height / 2f, point[1], .001f)
        assertNull(CanvasFit.scale(0, height, 1920, 1080, toEdges = false))
    }
}
