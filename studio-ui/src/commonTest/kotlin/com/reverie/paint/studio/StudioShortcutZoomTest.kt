// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.input.key.Key
import kotlin.test.*

class StudioShortcutZoomTest {
    private val state = StudioState()
    private val keyboard = state.keyboard
    private val view = state.viewport.apply {
        resize(600, 400, 1200, 800)
        pan(21f, -14f)
        rotate(clockwise = true)
        mirror()
        mirror(vertical = true)
    }

    private fun point(x: Float, y: Float) = FloatArray(2).also { view.screenToDoc(x, y, it) }

    private fun checkZoomAt(x: Float, y: Float, time: Long, increase: Boolean = true) {
        val before = point(x, y)
        val zoom = view.view.zoom
        val key = if (increase) Key.Equals else Key.Minus
        val command = if (increase) Command.ZoomIn else Command.ZoomOut
        assertTrue(keyboard.accept(key, command, time))
        state.zoomFromShortcut(increase)
        assertEquals(if (increase) zoom * 1.2f else zoom / 1.2f, view.view.zoom, .0001f)
        val after = point(x, y)
        for (i in before.indices) assertEquals(before[i], after[i], .001f)
    }

    @Test fun repeatsKeepTheirFirstAnchorAcrossMotionAndButtonsUntilKeyUp() {
        keyboard.zoomPoint(120f, 70f)
        checkZoomAt(120f, 70f, 100)
        keyboard.zoomPoint(480f, 230f)
        assertFalse(keyboard.accept(Key.Equals, Command.ZoomIn, 149))
        checkZoomAt(120f, 70f, 150)
        view.zoom(false)
        view.shortcutZoom.leave()
        checkZoomAt(120f, 70f, 200)
        keyboard.release(Key.Equals, 220)
        checkZoomAt(300f, 200f, 230)
        keyboard.release(Key.Equals, 240)
        keyboard.zoomPoint(480f, 230f)
        checkZoomAt(480f, 230f, 250, increase = false)
    }

    @Test fun penLiftExpiresAfterTheSharedGracePeriodAndFocusLossClearsHover() {
        view.shortcutZoom.point(520f, 72f, 600, 400, upTime = 100)
        checkZoomAt(520f, 72f, 1600)
        keyboard.release(Key.Equals, 1600)
        checkZoomAt(300f, 200f, 1601)
        keyboard.zoomPoint(84f, 90f)
        state.cancelShortcutInput()
        checkZoomAt(300f, 200f, 1800)
    }

    @Test fun resizingAndLoadingAnotherDocumentDiscardTheOldAnchor() {
        keyboard.zoomPoint(122f, 83f)
        view.resize(700, 420, 1200, 800)
        checkZoomAt(350f, 210f, 150)
        keyboard.release(Key.Equals, 160)
        keyboard.zoomPoint(83f, 100f)
        view.reset()
        checkZoomAt(350f, 210f, 200)
    }

    @Test fun lockedAndInteractingViewsRejectZoomKeys() {
        val before = view.view
        view.locked = true
        assertFalse(keyboard.accept(Key.Equals, Command.ZoomIn, 20))
        view.locked = false
        keyboard.down(StudioTool.Hand)
        assertFalse(keyboard.accept(Key.Equals, Command.ZoomIn, 90))
        keyboard.up()
        assertEquals(before, view.view)
        checkZoomAt(300f, 200f, 100)
    }
}
