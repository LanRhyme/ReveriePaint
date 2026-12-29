// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopTransformSelectionTest {
    private val ink = LayerInfo(1, "Ink", true, 255)
    private val targets = intArrayOf(0)

    @AfterTest
    fun close() = Core.closeDocument()

    private fun open(blank: Boolean = false) {
        val pixels = IntArray(80) { if (blank) 0 else -1 }
        assertTrue(Core.replaceDocument(10, 8, listOf(ink, ink), arrayOf(pixels, IntArray(80)), 0))
    }

    private fun confirm(dx: Float, mode: Int = 0) = Core.applyLayersTransform(
        targets, assertNotNull(Core.transformBounds(targets, mode)), dx, 0f, 1f, 1f, 0f, true,
        selectionMode = mode, stashSelection = true,
    )

    @Test
    fun unchangedTransformTemporarilyHidesSoftMaskWithoutCreatingOrTaggingHistory() {
        open()
        assertTrue(Core.selectEllipse(2, 2, 5, 4))
        assertTrue(Core.adjustSelection(0, 0, 1))
        val before = Core.info()
        val mask = assertNotNull(before.selection)
        fun clipped() = IntArray(mask.width * mask.height).also { assertTrue(Core.copySelection(it)) }
        val pixels = clipped()
        assertTrue(pixels.any { (it ushr 24) in 1..254 })
        val revision = Core.selectionRevision()
        assertTrue(confirm(0f))
        assertEquals(before.copy(selection = null), Core.info())
        assertTrue(Core.storedSelections().isEmpty())
        assertFalse(Core.saveSelection("hidden", "Hidden"))
        assertTrue(Core.hasTransformSelection())
        val hidden = Core.selectionRevision()
        assertTrue(hidden > revision)
        assertTrue(Core.resolveTransformSelection(true))
        assertTrue(Core.selectionRevision() > hidden)
        assertFalse(Core.resolveTransformSelection(true))
        assertEquals(before, Core.info())
        assertContentEquals(pixels, clipped())

        assertTrue(confirm(0f))
        val discarded = Core.selectionRevision()
        assertTrue(Core.resolveTransformSelection(false))
        assertEquals(discarded, Core.selectionRevision())
        assertFalse(Core.resolveTransformSelection(false))
        assertNull(Core.info().selection)
        assertTrue(Core.undo())
        assertTrue(Core.redo())
        assertFalse(Core.hasTransformSelection())
    }

    @Test
    fun redoAlwaysOffersTheMovedOutlineEvenAfterRestoringOrDiscardingIt() {
        for (blank in listOf(false, true)) {
            open(blank)
            assertTrue(Core.selectLasso(intArrayOf(1, 1, 5, 1, 4, 5, 2, 4)))
            val before = Core.info()
            val original = assertNotNull(before.selection)
            assertTrue(confirm(2f))
            val hidden = Core.info()
            assertEquals(before.undoCount + 1, hidden.undoCount)
            assertEquals(blank, before.revision == hidden.revision)
            assertNull(hidden.selection)
            assertTrue(Core.hasTransformSelection())

            for (restore in listOf(null, true, false)) {
                if (restore != null) {
                    assertTrue(Core.resolveTransformSelection(restore))
                    assertFalse(Core.hasTransformSelection())
                    val moved = if (restore) original.copy(x = original.x + 2) else null
                    assertEquals(hidden.copy(selection = moved), Core.info())
                }
                assertTrue(Core.undo())
                assertFalse(Core.hasTransformSelection())
                assertEquals(before.copy(redoCount = 1), Core.info())
                assertTrue(Core.redo())
                assertTrue(Core.hasTransformSelection())
                assertEquals(hidden, Core.info())
            }
            assertTrue(Core.resolveTransformSelection(true))
            assertEquals(original.copy(x = original.x + 2), Core.info().selection)
        }
    }

    @Test
    fun aRemappedSoftMaskMatchesTheOrdinaryTransformAfterDiscardUndoAndRedo() {
        fun restoredMask(stash: Boolean): ByteArray {
            open()
            assertTrue(Core.selectEllipse(2, 2, 5, 3))
            assertTrue(Core.adjustSelection(0, 0, 1))
            val before = Core.info()
            assertTrue(Core.applyLayersTransform(
                targets, assertNotNull(Core.transformBounds(targets)), 0.25f, 0f, 1f, 1f, 33f, false,
                stashSelection = stash,
            ))
            if (stash) {
                assertTrue(Core.resolveTransformSelection(false))
                assertTrue(Core.undo())
                assertEquals(before.copy(redoCount = 1), Core.info())
                assertTrue(Core.redo())
                assertNull(Core.info().selection)
                assertTrue(Core.resolveTransformSelection(true))
            }
            assertTrue(Core.saveSelection("mask", "Mask"))
            return assertNotNull(Core.storedSelectionMask("mask"))
        }
        val expected = restoredMask(false)
        assertTrue(expected.any { (it.toInt() and 255) in 1..254 })
        assertContentEquals(expected, restoredMask(true))
    }

    @Test
    fun replayingConsecutiveTransformsKeepsEachOriginalMaskWithoutRestoringBetweenRedos() {
        open()
        assertTrue(Core.selectEllipse(1, 1, 4, 4))
        val first = assertNotNull(Core.info().selection)
        assertTrue(confirm(1f))
        assertTrue(Core.resolveTransformSelection(true))
        assertTrue(confirm(2f))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertEquals(first, Core.info().selection)
        assertTrue(Core.redo())
        assertTrue(Core.hasTransformSelection())
        assertTrue(Core.redo())
        assertTrue(Core.resolveTransformSelection(true))
        assertEquals(first.copy(x = 4), Core.info().selection)
        assertTrue(Core.undo())
        assertEquals(first.copy(x = 2), Core.info().selection)
    }

    @Test
    fun unrelatedHistoryCannotReviveThePromptOrReplaceTheTransformResult() {
        open()
        assertTrue(Core.setSelection(1, 1, 3, 3))
        val before = Core.info()
        assertTrue(confirm(2f))
        assertTrue(Core.setLayerVisible(1, false))
        assertFalse(Core.hasTransformSelection())
        assertTrue(Core.undo())
        assertFalse(Core.hasTransformSelection())
        assertTrue(Core.undo())
        assertEquals(before.copy(redoCount = 2), Core.info())
        assertTrue(Core.redo())
        assertTrue(Core.hasTransformSelection())
        assertTrue(Core.redo())
        assertFalse(Core.hasTransformSelection())
        assertNull(Core.info().selection)

        assertTrue(Core.setSelection(2, 1, 3, 3))
        assertTrue(confirm(1f))
        assertTrue(Core.selectLayer(1))
        assertFalse(Core.resolveTransformSelection(true))
        assertTrue(Core.selectLayer(0))
        assertTrue(Core.setSelection(2, 1, 3, 3))
        assertTrue(confirm(1f))
        assertTrue(Core.setSelection(6, 2, 1, 2))
        assertFalse(Core.resolveTransformSelection(true))
        assertEquals(SelectionRect(6, 2, 1, 2), Core.info().selection)
        assertTrue(confirm(1f))
        open()
        assertFalse(Core.hasTransformSelection())
        assertFalse(Core.resolveTransformSelection(true))
    }

    @Test
    fun rejectedTransformsAndNonMoveActionsNeverStashTheSelection() {
        open()
        assertTrue(Core.setSelection(1, 1, 3, 3))
        val before = Core.info()
        assertFalse(confirm(15f))
        assertFalse(confirm(1f, mode = 1))
        assertFalse(confirm(1f, mode = 2))
        assertEquals(before, Core.info())
        assertFalse(Core.hasTransformSelection())
        assertTrue(Core.deselect())
        assertTrue(confirm(1f))
        assertFalse(Core.hasTransformSelection())
    }
}
