// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.workspace.DockItem.*
import kotlin.test.*

class SharedWorkspaceWindowsTest {
    @Test fun temporaryPickerIsIndependentFromLegacyWindowsAndNeverReplacesAPermanentPanel() {
        val original = Workspace.default().hide(BRUSH).copy(locked = true)
        val anchor = PaletteAnchor(100f, 50f)
        val holding = WorkspaceWindows(original).toggleTemporaryColor(anchor)
        assertTrue(holding.visible(QUICK_COLOR, studio = true))
        assertFalse(holding.visible(QUICK_COLOR, studio = false))
        assertTrue(holding.layout.needsBrushPopup)
        assertSame(original, holding.layout)
        val updated = holding.restoreLegacy(QUICK_COLOR, open = true).dismissTemporaryColor()
        assertTrue(updated.visible(QUICK_COLOR, studio = false))
        assertFalse(updated.visible(QUICK_COLOR, studio = true))
        val permanent = original.copy(locked = false).focus(QUICK_COLOR)
        val switched = holding.withLayout(permanent)
        assertNull(switched.temporaryColor)
        assertSame(switched, switched.toggleTemporaryColor(anchor))
        assertTrue(switched.visible(QUICK_COLOR, studio = true))
    }

    @Test fun paletteClampsToFloatingAreaAndScalesLocalPointerPixels() {
        val canvas = DockRect(100f, 40f, 900f, 650f)
        val area = DockRect(10f, 0f, 1100f, 710f)
        val rect = PaletteAnchor(400f, 500f).bounds(canvas, area, 2f)
        assertEquals(300f, rect.x + rect.w / 2)
        assertEquals(290f, rect.y + rect.h / 2)
        assertEquals(PaletteAnchor().bounds(canvas, area, 1f),
            PaletteAnchor(Float.NaN, Float.POSITIVE_INFINITY).bounds(canvas, area, 0f))
        val tiny = DockRect(10f, 10f, 90f, 75f)
        assertEquals(tiny, PaletteAnchor(-90f, 2000f).bounds(canvas, tiny, 1f))
    }

    @Test fun documentChangesRestoreTheTimelineAndPreserveTheLayoutLock() {
        val start = Workspace.default().copy(locked = true)
        val animated = start.forAnimationDocument(true)
        assertTrue(animated.locked)
        assertTrue(animated.visible(TIMELINE))
        assertSame(animated, animated.forAnimationDocument(true))
        val still = animated.forAnimationDocument(false)
        assertTrue(still.locked)
        assertEquals(start.main, still.main)
        assertEquals(animated, still.forAnimationDocument(true))
    }
}
