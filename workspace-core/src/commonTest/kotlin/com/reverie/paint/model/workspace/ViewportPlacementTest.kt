// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.workspace.DockItem.*
import kotlin.test.*

class ViewportPlacementTest {
    private val rect = DockRect(120f, 100f, 620f, 490f)
    private val behind = DockWindow(BRUSH.single(), rect)
    private val canvas = DockWindow(Tabs(listOf(CANVAS, REFERENCE), REFERENCE), rect)
    private val above = DockWindow(LAYERS.single(), rect)
    private val original = Workspace(EmptyDock, listOf(behind, canvas, above))

    @Test fun onlyHigherWindowsOccludeTheFloatingCanvas() {
        val g = DockGeometry(original, 1200f, 800f)
        assertEquals(0f, g.level(null))
        assertEquals(2f, g.level(g.viewport.window))
        assertEquals(listOf(above), g.windowsInFrontOf(g.viewport.window).map { it.window })
        assertEquals(rect.copy(y = rect.y + HANDLE_HEIGHT, h = rect.h - HANDLE_HEIGHT), g.viewport.tabBody)
        assertFalse(original.visible(CANVAS))
        val selected = g.preview(original.focus(CANVAS))
        assertTrue(selected.workspace.visible(CANVAS))
        assertEquals(3f, selected.level(selected.viewport.window))
        assertTrue(selected.windowsInFrontOf(selected.viewport.window).isEmpty())
        assertEquals(g.viewport.tabBody, selected.viewport.tabBody)
    }

    @Test fun dockingTheCanvasPutsAllFloatingWindowsAboveIt() {
        val docked = original.move(canvas.root, DockTarget(EmptyDock, Side.TAB), rect)
        val g = DockGeometry(docked, 1200f, 800f)
        assertNull(g.viewport.window)
        assertEquals(listOf(behind, above), g.windowsInFrontOf(g.viewport.window).map { it.window })
        assertEquals(DockRect(0f, HANDLE_HEIGHT, 1200f, 800f - HANDLE_HEIGHT), g.viewport.tabBody)
    }

    @Test fun floatingGroupsReserveBothTheGroupHeaderAndTheTabRow() {
        val split = Split(true, CANVAS.single(), REFERENCE.single())
        val window = DockWindow(split, rect)
        val g = DockGeometry(Workspace(EmptyDock, listOf(window)), 1200f, 800f)
        assertEquals(rect.y + 2 * HANDLE_HEIGHT, g.viewport.tabBody.y)
        assertEquals(rect.h - 2 * HANDLE_HEIGHT, g.viewport.tabBody.h)
        val tiny = DockGeometry(Workspace(CANVAS.single()), 0f, 12f)
        assertEquals(DockRect(0f, 12f, 0f, 0f), tiny.viewport.tabBody)
    }
}
