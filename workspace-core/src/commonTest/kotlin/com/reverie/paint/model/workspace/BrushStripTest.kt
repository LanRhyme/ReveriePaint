// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.workspace.DockItem.*
import kotlin.test.*

class BrushStripTest {
    private val layout = Workspace.default().focus(QUICK_BRUSH)
    private val win = layout.windows.single()

    @Test fun floatingStripRotatesAndRestoresWithoutAffectingOtherPanels() {
        assertEquals(BRUSH_STRIP_SIZE, win.bounds.w)
        val rotated = layout.rotateBrushStrip()
        val rect = rotated.windows.single().bounds
        assertEquals(BRUSH_STRIP_SIZE, rect.h)
        assertEquals(win.bounds.h, rect.w)
        assertEquals(rotated, rotated.hide(QUICK_BRUSH).focus(QUICK_BRUSH))
        assertEquals(layout, rotated.rotateBrushStrip())
        val locked = rotated.copy(locked = true)
        assertSame(locked, locked.rotateBrushStrip())
        assertEquals(layout.main, rotated.main)
    }

    @Test fun shrinkingBothAxesPreservesAUsableStripAndFitsTheScreen() {
        val area = DockRect(0f, 0f, 460f, 300f)
        val narrow = DockRect(500f, 300f, 0f, 60f).fit(win.root, area)
        assertEquals(BRUSH_STRIP_SIZE, narrow.w)
        assertTrue(narrow.h > BRUSH_GRID_MIN)
        assertTrue(narrow.y + narrow.h <= area.h)
        val short = DockRect(10f, 80f, 70f, 20f).fit(win.root, area)
        assertEquals(BRUSH_STRIP_SIZE, short.h)
        assertTrue(short.w > BRUSH_GRID_MIN)
    }

    @Test fun oldFloatingGridsStayUnchangedUntilRotated() {
        val grid = win.bounds.copy(w = 266f, h = 228f)
        val saved = layout.resize(win, grid)
        assertEquals(grid, DockGeometry(saved, 900f, 640f).floating.single().bounds)
        assertEquals(grid.copy(w = BRUSH_STRIP_SIZE, h = 266f), saved.rotateBrushStrip().windows.single().bounds)
    }

    @Test fun allFourEdgesPreviewAndCommitOneStrip() {
        val geometry = DockGeometry(layout, 1000f, 720f)
        for ((x, y) in listOf(1f to 360f, 999f to 360f, 500f to 1f, 500f to 719f)) {
            val drag = DockDrag.Move(geometry, win.root, win.bounds, 80f, 76f, DockPointer.TOUCH)
            val preview = assertNotNull(drag.update(x, y))
            val next = drag.drop(x, y)
            val placed = geometry.preview(next).cells.single { it.node.isBrushStrip }
            assertEquals(preview.bounds, placed.bounds)
            assertEquals(BRUSH_STRIP_SIZE, if (x == 500f) placed.bounds.h else placed.bounds.w)
            assertTrue(next.windows.isEmpty())
            assertEquals(next.main, next.hide(QUICK_BRUSH).focus(QUICK_BRUSH).main)
        }
    }

    @Test fun tabGroupKeepsItsEditorWidthAndAllowsTabSwitchesWhenLocked() {
        val target = DockTarget(checkNotNull(layout.find(LAYERS)), Side.TAB)
        val grouped = layout.move(win.root, target, win.bounds)
        val tabs = checkNotNull(grouped.find(QUICK_BRUSH))
        assertFalse(tabs.isBrushStrip)
        assertTrue(DockRect(0f, 0f, 48f, 300f).fit(tabs, DockRect(0f, 0f, 800f, 600f)).w >= 260f)
        assertTrue(grouped.copy(locked = true).focus(BRUSH).visible(BRUSH))
    }
}
