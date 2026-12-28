// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.CanvasViewportTransform
import kotlin.test.*

class StudioViewCommandsTest {
    private fun transformed() = StudioViewport().apply {
        resize(400, 300, 800, 600, fitToEdges = true)
        mirror()
        mirror(vertical = true)
        applyGesture(CanvasViewportTransform(1.25f, 90f, 35f, -20f))
    }

    @Test fun actualPixelsChangesOnlyScaleAndUpdatesPointerMapping() {
        val viewport = transformed()
        val before = viewport.view
        viewport.actualSize()
        assertEquals(1f, viewport.scale)
        assertEquals(before.copy(zoom = 2f), viewport.view)
        assertTrue(viewport.mirrored && viewport.flippedY)

        val point = FloatArray(2)
        viewport.screenToDoc(200f + before.panX + 10f, 150f + before.panY, point)
        // With a quarter turn and both mirrors, screen right is document down.
        assertEquals(400f, point[0], .001f)
        assertEquals(310f, point[1], .001f)
    }

    @Test fun fitCentersAndStraightensTheCanvasWithoutUndoingMirrors() {
        val viewport = transformed()
        viewport.fitCanvas()
        assertEquals(CanvasViewportTransform(1f, 0f, 0f, 0f), viewport.view)
        assertEquals(.5f, viewport.scale)
        assertTrue(viewport.mirrored && viewport.flippedY)
        val point = FloatArray(2)
        viewport.screenToDoc(30f, 40f, point)
        assertEquals(740f, point[0], .001f)
        assertEquals(520f, point[1], .001f)
    }

    @Test fun lockBlocksBothCommandsButAllowsAFullDocumentReset() {
        val viewport = transformed()
        val before = viewport.view
        viewport.locked = true
        viewport.actualSize()
        assertEquals(before, viewport.view)
        viewport.fitCanvas()
        assertEquals(before, viewport.view)
        assertTrue(viewport.mirrored && viewport.flippedY)

        viewport.reset()
        assertEquals(CanvasViewportTransform(1f, 0f, 0f, 0f), viewport.view)
        assertFalse(viewport.mirrored || viewport.flippedY)
        assertTrue(viewport.locked)
    }
}
