/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CanvasFitTest {
    private val tolerance = 0.001f

    @Test
    fun `default fit keeps six percent of the viewport on each side`() {
        assertBounds(2000, 1200, 4000, 2400, false, 120f, 72f)
    }

    @Test
    fun `matching aspect ratios reach all four edges when scaling up or down`() {
        assertBounds(2000, 1200, 4000, 2400, true, 0f, 0f)
        assertBounds(2000, 1200, 500, 300, true, 0f, 0f)
    }

    @Test
    fun `different aspect ratios keep the entire document centered after resize and crop`() {
        assertBounds(1200, 2000, 2000, 1200, true, 0f, 640f)
        assertBounds(2000, 1200, 1200, 2000, true, 640f, 0f)
        assertBounds(2000, 1200, 1200, 1200, true, 400f, 0f)
        assertBounds(2000, 1200, 1200, 1200, false, 472f, 72f)
    }

    @Test
    fun `missing dimensions do not replace the last valid fit`() {
        assertNull(CanvasFit.scale(0, 600, 800, 600, true))
        assertNull(CanvasFit.scale(800, -1, 800, 600, false))
        assertNull(CanvasFit.scale(800, 600, -1, 600, false))
        assertNull(CanvasFit.scale(800, 600, 800, 0, true))
    }

    private fun assertBounds(
        viewW: Int,
        viewH: Int,
        docW: Int,
        docH: Int,
        toEdges: Boolean,
        marginX: Float,
        marginY: Float,
    ) {
        val scale = requireNotNull(CanvasFit.scale(viewW, viewH, docW, docH, toEdges))
        val transform = CanvasViewTransform()
        transform.update(viewW, viewH, 0f, 0f, 1f, scale, 0f, docW, docH, docW, docH)
        val point = FloatArray(2)
        transform.docToScreen(0f, 0f, point)
        assertEquals(marginX, point[0], tolerance)
        assertEquals(marginY, point[1], tolerance)
        transform.docToScreen(docW.toFloat(), docH.toFloat(), point)
        assertEquals(viewW - marginX, point[0], tolerance)
        assertEquals(viewH - marginY, point[1], tolerance)
        transform.screenToDoc(viewW - marginX, viewH - marginY, point)
        assertEquals(docW.toFloat(), point[0], tolerance)
        assertEquals(docH.toFloat(), point[1], tolerance)
    }
}
