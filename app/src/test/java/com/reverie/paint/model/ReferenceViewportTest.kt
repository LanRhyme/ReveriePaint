// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReferenceViewportTest {
    private val frame = ReferenceViewport()

    private fun main(scale: Float = 1f, panX: Float = 0f, panY: Float = 0f) {
        frame.updateMain(400, 200, 800, 400, scale, 0f, panX, panY, false, false)
        frame.project(120f, 80f, 200f, 100f, 0f)
    }

    private fun checkPan(x: Float, y: Float) {
        assertEquals(x, frame.targetPanX, .001f)
        assertEquals(y, frame.targetPanY, .001f)
    }

    @Test
    fun `fit zoom and pan project the visible intersection only`() {
        main(.25f)
        assertEquals(4, frame.count)
        assertEquals(20f, (0 until frame.count).minOf(frame::x), .001f)
        assertEquals(220f, (0 until frame.count).maxOf(frame::x), .001f)
        main()
        assertEquals(70f, frame.x(0), .001f)
        assertEquals(55f, frame.y(0), .001f)
        main(2f)
        assertEquals(50f, frame.x(1) - frame.x(0), .001f)
        main(panX = 320f)
        assertFalse(frame.beginDrag(10f, 80f))
        assertTrue(frame.beginDrag(50f, 80f))
        main(panX = 800f)
        assertEquals(0, frame.count)
    }

    @Test
    fun `grabbing off center does not jump or accumulate errors between redraws`() {
        main()
        assertFalse(frame.beginDrag(65f, 80f))
        assertTrue(frame.beginDrag(80f, 63f))
        assertTrue(frame.dragTo(80f, 63f))
        checkPan(0f, 0f)
        assertTrue(frame.dragTo(100f, 73f))
        checkPan(-80f, -40f)
        main(panX = -80f, panY = -40f)
        assertTrue(frame.dragTo(110f, 73f))
        checkPan(-120f, -40f)
        assertTrue(frame.dragTo(500f, -60f))
        checkPan(-400f, 200f)
    }

    @Test
    fun `independent rotations and flips map drag axes through both transforms`() {
        frame.updateMain(200, 100, 800, 400, 1f, 90f, 0f, 0f, true, true)
        frame.project(120f, 80f, -200f, 100f, 90f)
        assertTrue(frame.beginDrag(120f, 80f))
        assertTrue(frame.dragTo(130f, 90f))
        checkPan(40f, -40f)
        frame.project(100f, 60f, 200f, 100f, 0f)
        assertTrue(frame.beginDrag(100f, 60f))
        assertTrue(frame.dragTo(110f, 60f))
        checkPan(0f, 40f)
    }

    @Test
    fun `rotated clipped corners stay inside the preview and hit testing rejects bounding box corners`() {
        frame.updateMain(100, 100, 100, 100, 1f, 45f, 0f, 0f, false, false)
        frame.project(50f, 50f, 100f, 100f, 0f)
        assertEquals(8, frame.count)
        for (i in 0 until frame.count) {
            assertTrue(frame.x(i) in -.001f..100.001f && frame.y(i) in -.001f..100.001f)
        }
        assertFalse(frame.beginDrag(3f, 3f))
        assertTrue(frame.beginDrag(50f, 4f))
    }

    @Test
    fun `empty scenes and invalid coordinates cannot drive a drag`() {
        main()
        assertFalse(frame.beginDrag(Float.NaN, 80f))
        assertTrue(frame.beginDrag(120f, 80f))
        assertFalse(frame.dragTo(Float.POSITIVE_INFINITY, 80f))
        assertTrue(frame.updateMain(0, 0, 800, 400, 1f, 0f, 0f, 0f, false, false))
        assertFalse(frame.dragTo(120f, 80f))
        main()
        frame.project(50f, 50f, 0f, 100f, 0f)
        assertFalse(frame.beginDrag(50f, 50f))
    }
}
