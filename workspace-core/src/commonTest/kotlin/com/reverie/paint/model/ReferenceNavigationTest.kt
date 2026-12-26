// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class ReferenceNavigationTest {
    private val frame = ReferenceViewport()
    private val pixel = FloatArray(2)

    @Test fun clicksCanRecoverACompletelyOffscreenImageThenContinueDragging() {
        frame.updateMain(400, 200, 800, 400, 1f, 0f, 4000f, -900f, false, false)
        frame.project(120f, 80f, 200f, 100f, 0f)
        assertEquals(0, frame.count)
        assertFalse(frame.beginDrag(120f, 80f))
        assertFalse(frame.centerAt(12f, 40f))
        assertTrue(frame.centerAt(170f, 55f))
        assertEquals(-200f, frame.targetPanX, .001f)
        assertEquals(100f, frame.targetPanY, .001f)
        assertTrue(frame.dragTo(800f, 400f))
        assertEquals(-400f, frame.targetPanX, .001f)
        assertEquals(-200f, frame.targetPanY, .001f)
    }

    @Test fun aPreviewPointMapsToTheMainCenterAcrossIndependentFlipsAndRotations() {
        for (angle in listOf(0f, 15f, 45f, 90f, 170f, -140f)) {
            for (mirror in listOf(true, false)) {
                fun project(x: Float, y: Float) {
                    frame.updateMain(300, 180, 600, 400, 1.2f, angle, x, y, mirror, false)
                    frame.project(160f, 110f, -260f, 160f, 30f)
                }
                project(40f, -25f)
                assertTrue(frame.mainPoint(172f, 95f, pixel))
                val expectedX = 40f + 150f - pixel[0]
                val expectedY = -25f + 90f - pixel[1]
                assertTrue(frame.centerAt(172f, 95f))
                assertEquals(expectedX, frame.targetPanX, .001f)
                assertEquals(expectedY, frame.targetPanY, .001f)
                project(frame.targetPanX, frame.targetPanY)
                assertTrue(frame.mainPoint(172f, 95f, pixel))
                assertEquals(150f, pixel[0], .001f)
                assertEquals(90f, pixel[1], .001f)
                assertTrue(frame.beginDrag(172f, 95f))
            }
        }
    }

    @Test fun invalidOrMissingProjectionsCannotReuseAnEarlierThumbnail() {
        frame.updateMain(300, 200, 800, 400, 1f, 0f, 0f, 0f, false, false)
        assertFalse(frame.centerAt(100f, 50f))
        frame.project(100f, 50f, 200f, 100f, 0f)
        assertFalse(frame.mainPoint(100f, 50f, FloatArray(1)))
        assertFalse(frame.mainPoint(Float.NaN, 50f, pixel))
        assertFalse(frame.centerAt(100f, Float.NEGATIVE_INFINITY))
        assertTrue(frame.centerAt(100f, 50f))
        frame.project(100f, 50f, 200f, 0f, 0f)
        assertFalse(frame.mainPoint(100f, 50f, pixel))
        assertFalse(frame.centerAt(100f, 50f))
        assertFalse(frame.dragTo(100f, 50f))
    }
}
