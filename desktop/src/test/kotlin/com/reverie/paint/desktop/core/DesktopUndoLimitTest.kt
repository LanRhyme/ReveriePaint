// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.LayerAdjustment
import com.reverie.paint.document.NodeAction
import com.reverie.paint.model.UndoLimits
import kotlin.test.*

class DesktopUndoLimitTest {
    @AfterTest fun close() {
        Core.setUndoLimit(UndoLimits.DEFAULT)
        Core.closeDocument()
    }

    @Test fun clearingBothStacksKeepsTheProjectionNodesMasksAndStoredSelection() {
        assertTrue(Core.newDocument(8, 8, 0))
        assertFalse(Core.clearUndoHistory(0, 0))
        assertTrue(Core.fill(0, 0, 0xff0088ff.toInt()))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertTrue(Core.setSelection(1, 1, 2, 2))
        assertTrue(Core.fill(1, 1, 0xff000000.toInt()))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.saveSelection("a", "Corner"))
        assertTrue(Core.editNode(0, NodeAction.Group, name = "Group"))
        assertTrue(Core.editNode(1, NodeAction.AddAdjustment, LayerAdjustment.Invert.encode()))
        assertTrue(Core.renameLayer(0, "Temporary"))
        assertTrue(Core.undo())
        val before = Core.info()
        val regions = Core.storedSelections()
        val mask = IntArray(64).also { assertTrue(Core.readLayer(0, it, mask = true)) }
        val projection = IntArray(64) { Core.pick(it % 8, it / 8) }
        assertNotNull(before.selection)
        assertTrue(before.canUndo && before.canRedo)
        assertFalse(Core.clearUndoHistory(before.undoCount, 0))
        assertEquals(before, Core.info())
        assertTrue(Core.clearUndoHistory(before.undoCount, before.redoCount))
        assertFalse(Core.undo())
        assertFalse(Core.redo())
        assertEquals(before.copy(undoCount = 0, redoCount = 0), Core.info())
        assertEquals(regions, Core.storedSelections())
        assertContentEquals(mask, IntArray(64).also { assertTrue(Core.readLayer(0, it, mask = true)) })
        assertContentEquals(projection, IntArray(64) { Core.pick(it % 8, it / 8) })
        assertTrue(Core.renameLayer(0, "New edit"))
        assertTrue(Core.undo())
        assertFalse(Core.undo())
        assertTrue(Core.redo())
    }

    @Test fun clearingIsRejectedDuringLiveInkAndSelectionPreviews() {
        assertTrue(Core.newDocument(16, 16, 0))
        assertTrue(Core.renameLayer(0, "Keep me"))
        val before = Core.info()
        assertTrue(Core.beginStroke(8f, 8f, 1f, -1, 8f, Core.ROUND))
        assertFalse(Core.clearUndoHistory(before.undoCount, before.redoCount))
        Core.cancelStroke()
        assertEquals(before, Core.info())
        assertTrue(Core.beginSelectionPreview(true, 3, 3, 1))
        assertFalse(Core.clearUndoHistory(before.undoCount, before.redoCount))
        assertTrue(Core.cancelSelectionPreview())
        assertEquals(before, Core.info())
        assertTrue(Core.undo())
        assertTrue(Core.clearUndoHistory(0, 1))
        assertFalse(Core.redo())
    }

    @Test fun keepsTheNewestChangesAndPreservesPendingRedosWhenTheLimitChanges() {
        assertTrue(Core.newDocument(16, 16, 0))
        Core.setUndoLimit(200)
        repeat(210) { assertTrue(Core.renameLayer(0, "step ${it + 1}")) }
        assertEquals(200, Core.info().undoCount)
        repeat(35) { assertTrue(Core.undo()) }
        val previous = Core.info()
        Core.setUndoLimit(30)
        assertEquals(previous.copy(undoCount = 30), Core.info())
        repeat(35) { assertTrue(Core.redo()) }
        assertEquals(30, Core.info().undoCount)
        assertEquals("step 210", Core.info().layers.single().name)
        repeat(30) { assertTrue(Core.undo()) }
        assertFalse(Core.undo())
        assertEquals("step 180", Core.info().layers.single().name)
        assertTrue(Core.renameLayer(0, "fork"))
        assertFalse(Core.redo())
    }

    @Test fun usesTheAndroidBoundsForCorruptSettingsAndAllFourPresets() {
        for ((raw, expected) in listOf(-1 to 10, 30 to 30, 50 to 50, 100 to 100, 200 to 200, 999 to 200)) {
            assertEquals(expected, UndoLimits.normalize(raw))
            assertTrue(Core.newDocument(16, 16, 0))
            Core.setUndoLimit(raw)
            repeat(expected + 3) { assertTrue(Core.renameLayer(0, "edit $it")) }
            assertEquals(expected, Core.info().undoCount)
        }
        assertEquals(50, UndoLimits.normalize(null))
    }
}
