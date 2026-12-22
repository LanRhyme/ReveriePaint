// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.workspace.DockItem.*
import kotlin.test.*

class DockDragTest {
    private val box = DockRect(200f, 180f, 300f, 400f)
    private val panel = REFERENCE.single()
    private val window = DockWindow(panel, box)
    private val start = Workspace(CANVAS.single(), listOf(window))
    private val geometry = DockGeometry(start, 1200f, 800f)

    private fun drag(g: DockGeometry = geometry, pointer: DockPointer = DockPointer.TOUCH) =
        DockDrag.Move(g, panel, box, 227f, 192f, pointer)

    @Test fun firstRunLayoutSurvivesRestoreWithoutChangingTheLegacyModeInStudio() {
        for (enabled in listOf(true, false)) {
            for (mode in WorkspaceMode.entries) {
                val saved = mode.legacyFloating(enabled)
                assertEquals(mode, WorkspaceMode.restore(mode.name, saved))
                assertEquals(if (mode == WorkspaceMode.STUDIO) enabled else mode == WorkspaceMode.FLOATING, saved)
                assertEquals(saved, WorkspaceMode.restore(null, saved) == WorkspaceMode.FLOATING)
            }
        }
    }

    @Test fun aFreeMoveUsesTheOriginalPressIncludingTouchSlop() {
        val move = drag()
        assertNull(move.update(251f, 234f))
        assertEquals(box.copy(x = 224f, y = 222f), move.travel)
        val after = move.drop(440f, 330f)
        assertEquals(box.copy(x = 413f, y = 318f), after.windows.single().bounds)
        assertEquals(window, geometry.workspace.windows.single())
    }

    @Test fun releaseRechecksTheActualPointerInsteadOfUsingTheLastPreview() {
        val move = drag()
        val left = assertNotNull(move.update(2f, 200f))
        assertEquals(Side.LEFT, left.target?.side)
        val right = move.drop(1199f, 370f)
        assertEquals(listOf(CANVAS, REFERENCE), right.main.items)
        assertTrue(right.windows.isEmpty())
        assertEquals(start, geometry.workspace)
    }

    @Test fun leavingTheWindowByAFewPixelsDoesNotLoseEdgeDocking() {
        val move = drag()
        assertNotNull(move.update(1f, 300f))
        assertTrue(move.drop(-3f, 300f).windows.isEmpty())
    }

    @Test fun finePointersAndFingersReleaseAtDifferentDistances() {
        val split = Split(true, CANVAS.single(), LAYERS.single())
        val g = geometry.preview(start.copy(main = split))
        for (pointer in DockPointer.entries) {
            val move = drag(g, pointer)
            val x = pointer.perimeter
            val edge = assertNotNull(move.update(x, 310f))
            assertEquals(split, edge.target?.node)
            assertSame(edge, move.update(x + pointer.releaseMargin - .5f, 311f))
            val next = assertNotNull(move.update(x + pointer.releaseMargin + 1, 311f))
            assertEquals(Side.LEFT, next.target?.side)
            assertEquals(CANVAS.single(), next.target?.node)
        }
    }

    @Test fun shiftFloatsInsteadOfSnappingAndBypassesTheReleaseMargin() {
        val move = drag()
        assertNotNull(move.update(6f, 220f))
        assertNull(move.update(6f, 220f, floatOnly = true))
        val after = move.drop(3f, 220f, floatOnly = true)
        assertEquals(CANVAS.single(), after.main)
        assertEquals(box.copy(x = 0f, y = 208f), after.windows.single().bounds)
        assertNotNull(move.update(5f, 220f))
    }

    @Test fun anEditorDividerAcceptsDropsAcrossTheTouchHitArea() {
        val group = Split(false, COLOR.single(), LAYERS.single())
        val g = DockGeometry(start.copy(main = Split(true, CANVAS.single(), group)), 1260f, 920f)
        val b = g.dividers.last().grip
        val move = drag(g)
        val first = assertNotNull(move.update(b.x + 160, b.y - 4))
        assertEquals(DockTarget(COLOR.single(), Side.BELOW), first.target)
        assertSame(first, move.update(b.x + 161, b.y + b.h + 4))
        val result = move.drop(b.x + 160, b.y + 2)
        assertSame(first.layout, result)
        assertEquals(listOf(CANVAS, COLOR, REFERENCE, LAYERS), result.main.items)
        val placed = g.preview(result).cells.single { it.node == panel }
        assertEquals(first.bounds, placed.bounds)
    }

    @Test fun aFloatingGroupReceivesTheDropBeforeTheCanvasBehindIt() {
        val group = DockWindow(Split(false, COLOR.single(), LAYERS.single()), DockRect(540f, 140f, 350f, 560f))
        val g = DockGeometry(start.copy(windows = listOf(group, window)), 1300f, 900f)
        val divider = g.dividers.single().grip
        val result = drag(g).drop(665f, divider.y + 2)
        assertEquals(CANVAS.single(), result.main)
        assertEquals(listOf(COLOR, REFERENCE, LAYERS), result.windows.single().root.items)
    }

    @Test fun tabIndicatorMatchesTheInsertedPositionAndWidth() {
        val tabs = Tabs(listOf(COLOR, LAYERS))
        val g = DockGeometry(start.copy(main = Split(true, CANVAS.single(), tabs)), 1200f, 800f)
        val b = g.cells.single { it.node == tabs }.bounds
        val move = drag(g)
        val hint = assertNotNull(move.update(b.x + 44f, 22f))
        assertEquals(COLOR, hint.target?.before)
        val marker = assertNotNull(hint.tabMarker)
        assertEquals(b.x + TAB_GRIP, marker.x, .01f)
        assertEquals((b.w - TAB_GRIP - TAB_CLOSE) / 3, marker.w, .01f)
        val after = move.drop(b.x + b.w - 32f, 22f)
        assertEquals(listOf(COLOR, LAYERS, REFERENCE), after.find(REFERENCE)?.items)
    }

    @Test fun flushHeaderLeavesRoomForBothTabSortingAndWholeEdgeDocking() {
        val tabs = Tabs(listOf(COLOR, LAYERS))
        val g = geometry.preview(start.copy(main = Split(true, CANVAS.single(), tabs)))
        val x = g.cells.single { it.node == tabs }.bounds.x + 52f
        for (pointer in DockPointer.entries) {
            val move = drag(g, pointer)
            val hint = assertNotNull(move.update(x, HANDLE_HEIGHT / 2))
            assertEquals(DockTarget(tabs, Side.TAB, COLOR), hint.target)
            val edge = assertNotNull(move.update(x, 1f))
            assertEquals(DockTarget(g.workspace.main, Side.ABOVE), edge.target)
            assertEquals(hint.target, move.update(x, HANDLE_HEIGHT / 2)?.target)
        }
    }

    @Test fun reorderingWithinAGroupKeepsOneInstance() {
        val tabs = Tabs(listOf(REFERENCE, COLOR, LAYERS))
        val g = DockGeometry(Workspace(Split(true, CANVAS.single(), tabs)), 1400f, 920f)
        val b = g.cells.single { it.node == tabs }.bounds
        val move = DockDrag.Move(g, panel, b, b.x + 74f, 18f, DockPointer.MOUSE)
        val result = move.drop(b.x + b.w - 60f, 17f)
        assertEquals(listOf(COLOR, LAYERS, REFERENCE), result.find(REFERENCE)?.items)
        assertEquals(1, result.items.count { it == REFERENCE })
    }

    @Test fun resizeUsesSafeBoundsAndKeepsTheUpperLeftCornerFixed() {
        val g = DockGeometry(start, 1200f, 800f, DockRect(10f, 0f, 1170f, 770f))
        val resize = DockDrag.Resize(g, window, box, 496f, 570f)
        val hint = assertNotNull(resize.update(1800f, 1100f))
        assertEquals(DockRect(200f, 180f, 980f, 590f), hint.bounds)
        assertEquals(hint.bounds, resize.drop(1900f, 1100f).windows.single().bounds)
    }

    @Test fun dividerKeepsTheInitialGrabOffset() {
        val g = DockGeometry(Workspace(Split(true, CANVAS.single(), COLOR.single())), 1200f, 800f)
        val divider = g.dividers.single()
        val x = divider.grip.x + 5f
        val drag = DockDrag.Divide(g, divider, x, 120f)
        val hint = assertNotNull(drag.update(x + 32f, 170f))
        assertEquals(divider.grip.x + 32f, hint.bounds.x, .01f)
        assertEquals(hint.bounds, g.preview(drag.drop(x + 32f, 170f)).dividers.single().grip)
    }

    @Test fun cancellationInvalidPositionsAndLockedLayoutsNeverMutateTheWorkspace() {
        val move = drag()
        assertNotNull(move.update(2f, 160f))
        assertSame(start, geometry.workspace)
        assertSame(start, move.drop(Float.NaN, 580f))
        val locked = start.copy(locked = true)
        val lockedDrag = drag(geometry.preview(locked))
        assertNull(lockedDrag.update(4f, 650f))
        assertSame(locked, lockedDrag.drop(4f, 650f))
    }
}
