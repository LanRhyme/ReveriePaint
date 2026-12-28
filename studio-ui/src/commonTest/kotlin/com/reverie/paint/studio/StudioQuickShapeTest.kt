// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.model.QuickShapeType
import com.reverie.paint.model.QuickShapeViewportGesture
import kotlin.test.*

class StudioQuickShapeTest {
    private val line = QuickShapeResult(QuickShapeType.LINE, listOf(Point2D(0f, 0f), Point2D(200f, 0f)))
    private var finished: Boolean? = null
    private val draft = StudioQuickShape().apply {
        begin(line, line.points.last(), QuickShapeOptions(), {}) { finished = it }
        up()
        edit()
    }

    @Test fun handleRadiusAndBlankTapSlopStayInScreenDp() {
        draft.down(47.99f, 0f, 2f)
        draft.up()
        assertNull(finished)
        draft.down(48f, 0f, 2f)
        draft.drag(48f, 4f)
        draft.up()
        assertEquals(line, draft.shape)
        assertEquals(false, finished)
    }

    @Test fun movingTheWholeShapeDoesNotAlsoConfirmIt() {
        assertEquals(0f, draft.motion?.progress)
        draft.down(100f, 100f, 2f)
        draft.drag(100f, 105f)
        draft.up()
        assertNull(draft.motion)
        assertEquals(Point2D(0f, 5f), draft.shape?.points?.first())
        assertNull(finished)
        draft.animatedChange(line)
        assertEquals(Point2D(0f, 5f), draft.motion?.previous?.points?.first())
        draft.reset()
        assertNull(draft.motion)
    }

    @Test fun releasingTheContourModifierAndLiftingAfterAPinchAreNotBlankTaps() {
        draft.reshapeHeld = true
        draft.down(100f, 100f, 1f)
        draft.reshapeHeld = false
        draft.drag(120f, 120f)
        draft.up()
        draft.down(100f, 100f, 1f)
        draft.interruptEdit()
        draft.drag(140f, 150f)
        draft.up()
        assertEquals(line, draft.shape)
        assertNull(finished)
    }

    @Test fun lockedEditorCanStillPanWhilePinching() {
        val viewport = StudioViewport().apply {
            resize(500, 500, 500, 500)
            locked = true
        }
        val pinch = QuickShapeViewportGesture()
        fun move(x: Float) = pinch.update(1L, 0f, 0f, 2L, x, 0f, 500, 500, 1f, 0f, 0f, true)
        assertFalse(move(100f))
        assertTrue(move(140f))
        viewport.applyShapeGesture(pinch)
        assertEquals(1f, viewport.view.zoom)
        assertEquals(20f, viewport.view.panX)
    }
}
