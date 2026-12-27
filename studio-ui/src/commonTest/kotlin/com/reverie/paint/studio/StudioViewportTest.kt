// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import kotlin.test.*

class StudioViewportTest {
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

    @Test fun lockedViewsBlockNavigationButStillAcceptSizeAndFitChanges() {
        val view = StudioViewport()
        view.resize(500, 360, 1000, 720)
        val original = view.view
        val scale = view.scale
        view.locked = true
        view.pan(12f, 16f)
        view.zoom(true)
        view.rotate(true)
        view.mirror(vertical = true)
        assertEquals(original, view.view)
        assertFalse(view.flippedY)
        view.resize(0, 0, 1000, 720)
        assertEquals(scale, view.scale)
        view.resize(500, 360, 1000, 720, fitToEdges = true)
        assertTrue(view.scale > scale)
        assertEquals(.5f, view.scale)
    }
}
