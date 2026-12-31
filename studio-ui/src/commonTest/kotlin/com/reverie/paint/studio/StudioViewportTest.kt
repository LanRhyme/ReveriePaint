// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.CanvasOrientation
import kotlin.test.*

class StudioViewportTest {
    @Test fun documentOrientationIsAbsoluteAndResetsPreviousMirrorsEvenWhenNavigationIsLocked() {
        val view = StudioViewport()
        view.resize(400, 300, 200, 150, fitToEdges = true)
        view.rotateQuarter(false)
        view.pan(27f, -8f)
        view.mirror()
        view.mirror(vertical = true)
        view.locked = true
        repeat(2) { view.reset(orientation = CanvasOrientation.PORTRAIT) }
        assertTrue(view.locked)
        assertFalse(view.mirrored || view.flippedY)
        assertEquals(90f, view.view.rotation)
        val point = FloatArray(2)
        view.docToScreen(120f, 75f, point)
        assertEquals(200f, point[0], .001f)
        assertEquals(190f, point[1], .001f)
        view.screenToDoc(200f, 190f, point)
        assertEquals(120f, point[0], .001f)
        assertEquals(75f, point[1], .001f)
        view.reset()
        assertEquals(0f, view.view.rotation)
    }

    @Test fun flipsUpdateBothTheDisplayedViewAndPointerCoordinates() {
        val view = StudioViewport()
        view.resize(400, 300, 200, 150, fitToEdges = true)
        val point = FloatArray(2)
        fun check(x: Float, y: Float) {
            view.screenToDoc(40f, 80f, point)
            assertEquals(x, point[0], .001f)
            assertEquals(y, point[1], .001f)
        }
        check(20f, 40f)
        view.mirror(vertical = true)
        check(20f, 110f)
        view.mirror()
        check(180f, 110f)
        view.reset()
        check(20f, 40f)
        assertFalse(view.flippedY || view.mirrored)
    }

    @Test fun flippingAroundTheViewportPreservesTheDocumentPointAtTheCenterEvenWhenRotated() {
        val view = StudioViewport()
        view.resize(500, 360, 900, 620)
        view.rotate(true)
        view.pan(25f, -22f)
        val old = FloatArray(2)
        val next = FloatArray(2)
        view.screenToDoc(250f, 180f, old)
        view.mirror(vertical = true)
        view.screenToDoc(250f, 180f, next)
        assertEquals(old[0], next[0], .001f)
        assertEquals(old[1], next[1], .001f)
    }

    @Test fun lockedViewsStillFlipAroundTheSameDocumentPoint() {
        val view = StudioViewport()
        view.resize(500, 360, 900, 620)
        view.rotate(true)
        view.pan(25f, -22f)
        view.locked = true
        val anchor = FloatArray(2)
        val current = FloatArray(2)
        view.screenToDoc(250f, 180f, anchor)
        for (vertical in listOf(false, true, false, true)) {
            val before = if (vertical) view.flippedY else view.mirrored
            view.mirror(vertical)
            assertEquals(!before, if (vertical) view.flippedY else view.mirrored)
            assertTrue(view.locked)
            view.screenToDoc(250f, 180f, current)
            assertEquals(anchor[0], current[0], .001f)
            assertEquals(anchor[1], current[1], .001f)
        }
        assertFalse(view.mirrored || view.flippedY)
    }

    @Test fun lockedViewsBlockNavigationButStillAcceptSizeAndFitChanges() {
        val view = StudioViewport()
        view.resize(500, 360, 1000, 720)
        val original = view.view
        val scale = view.scale
        view.locked = true
        view.pan(12f, 16f)
        view.zoom(true)
        view.rotate(true)
        assertEquals(original, view.view)
        view.resize(0, 0, 1000, 720)
        assertEquals(scale, view.scale)
        view.resize(500, 360, 1000, 720, fitToEdges = true)
        assertTrue(view.scale > scale)
        assertEquals(.5f, view.scale)
    }
}
