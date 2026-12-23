// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class InfiniteCanvasViewportTest {
    private fun center(state: CanvasViewportTransform, fit: Float): FloatArray {
        val view = CanvasViewTransform()
        view.update(
            1200, 800, state.panX, state.panY, state.zoom, fit, state.rotation,
            2048, 2048, 2048, 2048, true, false,
        )
        return FloatArray(2).also { view.screenToDoc(600f, 400f, it) }
    }

    @Test
    fun `quarter turns and angle reset preserve a distant mirrored center`() {
        val start = CanvasViewportTransform(2f, 310f, 10000f, -3500f)
        for (angle in listOf(40f, 220f, 0f)) {
            val result = InfiniteCanvasViewport.centered(
                start.zoom, start.rotation, start.panX, start.panY, 0.5f, newRotation = angle,
            )
            assertArrayEquals(center(start, 0.5f), center(result, 0.5f), 0.004f)
        }
    }

    @Test
    fun `pixel zoom uses actual display scale and retains the current center`() {
        val start = CanvasViewportTransform(2f, 30f, 310f, -215f)
        for (fit in listOf(0.1f, 0.3f, 1f, 2.75f)) {
            val result = InfiniteCanvasViewport.centered(
                start.zoom, start.rotation, start.panX, start.panY, fit, InfiniteCanvasViewport.pixelZoom(fit),
            )
            assertEquals(1f, result.zoom * fit, 1e-6f)
            assertArrayEquals(center(start, fit), center(result, fit), 0.002f)
        }
        assertEquals(128f, InfiniteCanvasViewport.pixelZoom(0.001f), 0f)
    }

    @Test
    fun `resizing or switching to infinite at the same size clamps around the center`() {
        val start = CanvasViewportTransform(0.1f, 0f, -320f, 50f)
        for (fit in listOf(0.5f, 1f)) {
            val result = InfiniteCanvasViewport.centered(
                start.zoom, start.rotation, start.panX, start.panY, 1f, newFit = fit,
            )
            assertEquals(0.125f, result.zoom * fit, 0f)
            assertArrayEquals(center(start, 1f), center(result, fit), 0.002f)
        }
    }
}
