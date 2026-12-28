// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class DesktopFreehandTest {
    @AfterTest fun close() = Core.closeDocument()

    private fun pixels() = Core.info().let { info ->
        IntArray(info.width * info.height).also { assertTrue(Core.render(it)) }
    }

    private fun dab(x: Float = 2.5f, y: Float = 1.5f, ink: Int = -1) {
        assertTrue(Core.beginStroke(x, y, 1f, ink, 1f, Core.ROUND))
    }

    @Test fun repeatedPreviewsRestoreExactSymmetryAndSelectionWithoutConsumingUndoOrRedo() {
        assertTrue(Core.newDocument(16, 8, 0))
        val initial = Core.info()
        assertTrue(Core.setSelection(2, 0, 12, 6))
        assertTrue(Core.renameLayer(0, "Future"))
        assertTrue(Core.undo())
        val before = Core.info()
        assertEquals(1, before.undoCount)
        assertEquals(1, before.redoCount)
        val blank = pixels()
        assertTrue(Core.beginSymmetricStroke(
            1f, 1f, .35f, 0xc04f62fd.toInt(), 4f, Core.SOFT, floatArrayOf(-1f, 0f, 16f, 0f, 1f, 0f),
        ))
        assertTrue(Core.moveStroke(floatArrayOf(4f, 2f, .8f, 3.5f, 6f, .4f), 2))
        val expected = pixels()
        assertNotEquals(0, expected[36])
        assertNotEquals(0, expected[43])
        assertEquals(0, expected[17])
        assertTrue(Core.stashFreehand())
        assertEquals(before, Core.info())
        assertFalse(Core.clearUndoHistory(before.undoCount, before.redoCount))
        assertContentEquals(blank, pixels())
        repeat(3) {
            dab(7.5f + it)
            assertFalse(Core.stashFreehand())
            Core.cancelStroke()
            assertContentEquals(blank, pixels())
        }
        dab(8.5f)
        assertTrue(Core.restoreFreehand())
        assertFalse(Core.restoreFreehand())
        assertContentEquals(expected, pixels())
        assertEquals(before.selection, Core.info().selection)
        assertFalse(Core.redo())
        assertTrue(Core.undo())
        assertEquals(before, Core.info())
        assertTrue(Core.undo())
        assertEquals(initial.copy(redoCount = 2), Core.info())
        assertContentEquals(blank, pixels())
        assertFalse(Core.undo())
        assertTrue(Core.redo())
        assertEquals(before, Core.info())
        assertContentEquals(blank, pixels())
        assertTrue(Core.redo())
        assertContentEquals(expected, pixels())
    }

    @Test fun emptyReplayCanBeRestoredAndAnAcceptedReplayDiscardsTheOriginal() {
        assertTrue(Core.newDocument(16, 8, 0))
        assertTrue(Core.setSelection(0, 0, 8, 8))
        val selected = Core.info()
        dab()
        val expected = pixels()
        assertTrue(Core.stashFreehand())
        dab(14.5f)
        assertFalse(Core.endStroke())
        assertTrue(Core.restoreFreehand())
        assertContentEquals(expected, pixels())
        assertTrue(Core.undo())
        dab()
        assertTrue(Core.stashFreehand())
        dab(5.5f)
        val fitted = pixels()
        assertFalse(expected.contentEquals(fitted))
        assertTrue(Core.endStroke())
        assertFalse(Core.restoreFreehand())
        assertContentEquals(fitted, pixels())
        assertTrue(Core.undo())
        assertEquals(selected.copy(redoCount = 1), Core.info())
        assertTrue(Core.undo())
        assertNull(Core.info().selection)
        assertFalse(Core.undo())
        assertTrue(Core.redo())
        assertEquals(selected.copy(redoCount = 1), Core.info())
        dab(3.5f)
        assertTrue(Core.stashFreehand())
        assertTrue(Core.restoreFreehand())
    }

    @Test fun failedStashLeavesTheStrokeOpenForPenUp() {
        assertTrue(Core.newDocument(16, 8, 0))
        assertFalse(Core.stashFreehand())
        assertTrue(Core.setSelection(0, 0, 8, 8))
        dab(14.5f)
        assertFalse(Core.stashFreehand())
        assertTrue(Core.moveStroke(floatArrayOf(2.5f, 1.5f, 1f), 1))
        assertTrue(Core.endStroke())
        assertNotEquals(0, Core.pick(2, 1))
        assertFalse(Core.restoreFreehand())
    }

    @Test fun changedLayerMaskSelectionOrDocumentCannotReceiveAnOldStroke() {
        assertTrue(Core.newDocument(16, 8, 0))
        assertTrue(Core.addLayer("Second"))
        dab()
        assertTrue(Core.stashFreehand())
        assertTrue(Core.selectLayer(0))
        assertFalse(Core.restoreFreehand())
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        dab(ink = 0xff000000.toInt())
        assertTrue(Core.stashFreehand())
        assertTrue(Core.selectLayer(0))
        assertFalse(Core.restoreFreehand())
        dab()
        assertTrue(Core.stashFreehand())
        assertTrue(Core.setSelection(10, 0, 6, 8))
        assertFalse(Core.restoreFreehand())
        assertTrue(Core.deselect())
        dab()
        assertTrue(Core.stashFreehand())
        assertTrue(Core.newDocument(16, 8, 0))
        assertFalse(Core.restoreFreehand())
        assertFalse(Core.undo())
        assertTrue(pixels().all { it == 0 })
    }

    @Test fun presetPreviewWhenAvailableSurvivesReplacementWithoutReplayingDynamics() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(128, 64, 0))
        assertNotNull(Core.loadKritaPreset("Basic_circle.kpp"))
        assertTrue(Core.beginPresetStroke(20f, 32f, 1f, -1, 16f, 1f, 0f, .1f, false, floatArrayOf()))
        assertTrue(Core.moveStroke(floatArrayOf(80f, 32f, .7f), 1))
        val expected = pixels()
        assertTrue(Core.stashFreehand())
        dab()
        assertTrue(Core.restoreFreehand())
        assertContentEquals(expected, pixels())
        assertTrue(Core.undo())
        assertFalse(Core.undo())
    }
}
