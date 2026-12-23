/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InfiniteCanvasZoomTest {
    @Test
    fun `minimum follows actual screen scale but still allows fitting a large document`() {
        for (fit in listOf(0.05f, 0.125f, 0.3f, 1f, 2f, 8f)) {
            val minimum = CanvasFit.minimumZoom(true, fit)
            assertEquals(minOf(fit, 0.125f), minimum * fit, 1e-6f)
            assertEquals(0.02f, CanvasFit.minimumZoom(false, fit), 0f)
            assertEquals(0.1f, CanvasFit.minimumZoom(false, fit, 0.1f), 0f)
        }
        for (fit in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(1f, CanvasFit.minimumZoom(true, fit), 0f)
        }
    }

    @Test
    fun `step uses the effective ratio and stays centered after reaching the floor`() {
        val minimum = CanvasFit.minimumZoom(true, 0.25f)
        val out = CanvasViewportStep.ZOOM_OUT
        val next = requireNotNull(out.apply(0.55f, 37f, 110f, -55f, false, minimum))
        assertEquals(minimum, next.zoom, 0f)
        assertEquals(100f, next.panX, 1e-4f)
        assertEquals(-50f, next.panY, 1e-4f)
        assertEquals(next, out.apply(next.zoom, next.rotation, next.panX, next.panY, false, minimum))
    }

    @Test
    fun `repeated shortcut preserves the pointer anchor and stops at the floor`() {
        val minimum = CanvasFit.minimumZoom(true, 0.25f)
        val key = ShortcutZoom()
        key.point(700f, 400f, 1000, 1000)
        val next = requireNotNull(key.step(0.55f, 0f, 90f, -45f, 1000, 1000, 0L, false, false, minimum))
        assertEquals(minimum, next.zoom, 0f)
        assertEquals(100f, next.panX, 1e-4f)
        assertEquals(-50f, next.panY, 1e-4f)
        assertNull(key.step(next.zoom, 0f, next.panX, next.panY, 1000, 1000, 1L, false, true, minimum))
    }

    @Test
    fun `pinch stops zooming at the floor without losing two finger panning`() {
        val pinch = QuickShapeViewportGesture()
        val minimum = CanvasFit.minimumZoom(true, 0.25f)
        fun frame(x: Float, radius: Float, z: Float, pan: Float) =
            pinch.update(1L, x - radius, 500f, 2L, x + radius, 500f, 1000, 1000, z, pan, 0f, false, minimum)
        assertFalse(frame(700f, 100f, 1f, 40f))
        assertTrue(frame(700f, 40f, 1f, 40f))
        assertEquals(minimum, pinch.zoom, 0f)
        assertEquals(120f, pinch.panX, 0f)
        assertTrue(frame(700f, 20f, pinch.zoom, pinch.panX))
        assertEquals(120f, pinch.panX, 0f)
        assertTrue(frame(710f, 10f, pinch.zoom, pinch.panX))
        assertEquals(130f, pinch.panX, 0f)
    }
}
