// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.*

class CanvasHoldRotationTest {
    private fun viewport() = StudioViewport().apply { resize(640, 480, 800, 600) }

    private fun point(degrees: Int): Offset {
        val radians = degrees * (PI / 180.0)
        return Offset(320f + 150f * cos(radians).toFloat(), 240f + 150f * sin(radians).toFloat())
    }

    @Test fun rotationKeepsTheCenterFixedAcrossMirroringAndPan() {
        val view = viewport().apply {
            mirror()
            mirror(vertical = true)
            zoom(true)
            pan(45f, -12f)
        }
        val zoom = view.view.zoom
        val center = FloatArray(2)
        view.screenToDoc(320f, 240f, center)
        val drag = CanvasHoldRotation(view, point(0), 100, 1f)
        assertTrue(drag.update(point(89), 150, false))
        assertEquals(90f, view.view.rotation)
        assertEquals(12f, view.view.panX, .001f)
        assertEquals(45f, view.view.panY, .001f)
        assertEquals(zoom, view.view.zoom)
        val after = FloatArray(2)
        view.screenToDoc(320f, 240f, after)
        assertEquals(center[0], after[0], .001f)
        assertEquals(center[1], after[1], .001f)
        assertTrue(drag.update(point(110), 200, true))
        assertEquals(90f, view.view.rotation)
    }

    @Test fun snapIsInclusiveWithoutLosingRawTravelAcrossTheAngleSeam() {
        val view = viewport()
        view.applyGesture(view.view.copy(rotation = 88f))
        val drag = CanvasHoldRotation(view, point(170), 0, 1f)
        for ((angle, expected) in listOf(170 to 90f, 174 to 90f, 175 to 93f, -175 to 103f, 165 to 83f)) {
            assertTrue(drag.update(point(angle), 500, false))
            assertEquals(expected, view.view.rotation, .001f)
        }
    }

    @Test fun gestureHoldIgnoresTheReleasePositionAndHasNoTapReset() {
        val view = viewport()
        view.applyGesture(view.view.copy(rotation = 27f))
        val origin = point(80)
        val hold = CanvasHoldRotation(view, origin, 100, 1f, longPress = true)
        assertTrue(hold.update(point(120), 210, false))
        assertEquals(27f, view.view.rotation)
        assertTrue(hold.update(point(150), 230, false))
        assertEquals(57f, view.view.rotation, .001f)
        assertTrue(hold.update(origin, 250, true))
        assertEquals(57f, view.view.rotation, .001f)
    }

    @Test fun tapWithinEightDpResetsRotationAndPanButNotZoom() {
        val view = viewport()
        view.applyGesture(view.view.copy(rotation = 90f, panX = 12f, panY = 45f, zoom = 2f))
        val origin = point(0)
        val before = view.view
        fun release(dx: Float, elapsed: Long) {
            val drag = CanvasHoldRotation(view, origin, 100, 2f)
            assertTrue(drag.update(origin + Offset(dx, 0f), 100 + elapsed, true))
        }
        release(16f, 299)
        release(0f, 300)
        assertEquals(before, view.view)
        release(15f, 299)
        assertEquals(0f, view.view.rotation)
        assertEquals(45f, view.view.panX, .001f)
        assertEquals(-12f, view.view.panY, .001f)
        assertEquals(2f, view.view.zoom)
    }

    @Test fun staleOrInvalidInputNeverOverwritesAnotherTransform() {
        fun check(change: StudioViewport.() -> Unit) {
            val view = viewport()
            val drag = CanvasHoldRotation(view, point(0), 0, 1f)
            change(view)
            val before = view.view
            assertFalse(drag.update(point(90), 100, false))
            assertFalse(drag.update(point(0), 200, true))
            assertEquals(before, view.view)
        }
        check { locked = true }
        check { pan(20f, 0f) }
        check { resize(640, 500, 800, 600) }
        check { resize(640, 480, 1600, 1200) }
        check { mirror() }
        check { mirror(vertical = true) }
        val view = viewport()
        val before = view.view
        assertFalse(CanvasHoldRotation(view, point(0), 0, 1f).update(Offset.Unspecified, 100, false))
        assertEquals(before, view.view)
    }
}
