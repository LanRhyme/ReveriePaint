// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import com.reverie.paint.model.workspace.*
import com.reverie.paint.model.workspace.DockItem.*
import kotlin.test.*

class DockInteractionTest {
    private val panel = LAYERS.single()
    private val box = DockRect(160f, 120f, 280f, 360f)
    private val window = DockWindow(panel, box)
    private val layout = Workspace(CANVAS.single(), listOf(window))
    private val changes = mutableListOf<Workspace>()
    private val left = Offset(2f, 300f)
    private val right = Offset(1198f, 300f)

    private fun input(workspace: Workspace = layout, focused: Boolean = true) =
        DockInteraction(DockGeometry(workspace, 1200f, 800f), focused, DockCursors()) { changes += it }

    private fun DockInteraction.drag() = DockDrag.Move(geometry, panel, box, 175f, 130f, DockPointer.MOUSE)

    @Test fun releasePublishesOneFinalLayoutEvenIfTheLastMoveWasElsewhere() {
        val input = input()
        val drag = input.drag()
        assertTrue(input.begin(drag))
        input.move(drag, left, shift = false)
        assertEquals(Side.LEFT, input.highlight?.target?.side)
        assertTrue(changes.isEmpty())
        input.release(drag, right, shift = false)
        input.release(drag, left, shift = false)
        assertEquals(listOf(CANVAS, LAYERS), changes.single().main.items)
        assertNull(input.highlight)
    }

    @Test fun escapeCancelsOnlyTheCurrentTransactionAndNeverCommitsOnRelease() {
        val input = input()
        val first = input.drag()
        val second = input.drag()
        assertFalse(input.onKey(Key.Escape, down = true))
        assertTrue(input.begin(first))
        assertFalse(input.begin(second))
        input.move(first, left, shift = false)
        assertTrue(input.onKey(Key.Escape, down = true))
        assertNull(input.highlight)
        assertTrue(input.begin(second))
        input.release(first, left, shift = false)
        assertTrue(changes.isEmpty())
        input.release(second, right, shift = false)
        assertEquals(listOf(CANVAS, LAYERS), changes.single().main.items)
    }

    @Test fun eitherShiftKeyChangesTheStationaryPreviewAndPointerModifiersWorkOnRelease() {
        val input = input()
        val drag = input.drag()
        input.begin(drag)
        input.move(drag, left, shift = false)
        input.onKey(Key.ShiftLeft, down = true)
        assertNull(input.highlight?.target)
        assertEquals(drag.travel, input.highlight?.bounds)
        input.onKey(Key.ShiftRight, down = true)
        input.onKey(Key.ShiftLeft, down = false)
        assertNull(input.highlight?.target)
        input.onKey(Key.ShiftRight, down = false)
        assertEquals(Side.LEFT, input.highlight?.target?.side)
        input.release(drag, left, shift = true)
        assertEquals(0f, changes.single().windows.single().bounds.x)
    }

    @Test fun focusLossOrExternalLayoutReplacementInvalidatesAllOldCallbacks() {
        val input = input()
        val drag = input.drag()
        input.begin(drag)
        input.move(drag, right, shift = false)
        input.dispose()
        assertFalse(input.begin(input.drag()))
        input.release(drag, right, shift = false)
        input.edit(layout.hide(LAYERS))
        assertNull(input.highlight)
        assertTrue(changes.isEmpty())
        val inactive = input(focused = false)
        assertFalse(inactive.begin(inactive.drag()))
    }

    @Test fun lockedWorkspaceStillAllowsTabSelectionAndUnlocking() {
        val locked = Workspace(Tabs(listOf(CANVAS, LAYERS)), locked = true)
        val input = input(locked)
        assertFalse(input.begin(input.drag()))
        input.edit(locked.hide(LAYERS))
        assertTrue(changes.isEmpty())
        input.edit(locked.focus(LAYERS))
        val selected = changes.single()
        assertTrue(selected.visible(LAYERS))
        assertTrue(selected.locked)
        assertNotNull(selected.find(CANVAS))
        input(selected).edit(selected.copy(locked = false))
        assertFalse(changes.last().locked)
    }

    @Test fun invalidCoordinatesAndCancelledDividerOrWindowResizesAreIgnored() {
        val split = Split(true, CANVAS.single(), BRUSH.single())
        val input = input(layout.copy(main = split))
        val g = input.geometry
        for (drag in listOf(
            input.drag(),
            DockDrag.Divide(g, g.dividers.single(), 600f, 100f),
            DockDrag.Resize(g, window, box, 440f, 480f),
        )) {
            assertTrue(input.begin(drag))
            input.move(drag, Offset(800f, 560f), shift = false)
            assertNotNull(input.highlight)
            input.move(drag, Offset.Unspecified, shift = false)
            assertNull(input.highlight)
            input.release(drag, left, shift = false)
        }
        assertTrue(changes.isEmpty())
    }
}
