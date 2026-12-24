/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import com.reverie.paint.model.DrawingGuideConfig
import com.reverie.paint.model.GuideMode
import com.reverie.paint.model.SymmetryType
import org.junit.Assert.*
import org.junit.Test

class TransformSessionStateTest {
    @Test
    fun `paste and copy commit at the original position while an unchanged move cancels`() {
        val session = TransformSessionState()
        val state = TransformState()
        assertFalse(session.needsAffineCommit(state))
        session.clipboardBounds = intArrayOf(4, 5, 60, 20)
        assertTrue(session.needsAffineCommit(state))
        session.finishPreview(session.beginPreviewOperation())
        assertFalse(session.needsAffineCommit(state))
        session.begin(copyOnly = true, selectionPending = false)
        assertTrue(session.needsAffineCommit(state))
        session.resetForDocument()
        state.tx = 1f
        assertTrue(session.needsAffineCommit(state))
    }

    @Test
    fun `cancel restores the original axis across preview resets without reverting other guide settings`() {
        val session = TransformSessionState()
        val original = DrawingGuideConfig(
            mode = GuideMode.SYMMETRY,
            symmetryCenterX = 0.25f,
            symmetryCenterY = 0.65f,
            symmetryRotationDeg = 38f,
            symmetryType = SymmetryType.KALEIDOSCOPE,
            symmetryRayCount = 6,
        )
        session.captureSymmetryAxis(original)
        val edited = DrawingGuideConfig(mode = GuideMode.SYMMETRY, opacity = 0.8f, assistedDrawing = true)
        val reset = session.beginCancellation()
        assertTrue(session.finishPreview(reset, resetCopyOnly = false))
        session.captureSymmetryAxis(edited)
        val restored = session.cancelSymmetryAxis(edited)
        assertEquals(original.copy(opacity = 0.8f, assistedDrawing = true), restored)
        assertSame(edited, session.cancelSymmetryAxis(edited))
    }

    @Test
    fun `commit keeps guide edits even if the pixel preview is cancelled because nothing moved`() {
        val session = TransformSessionState()
        session.captureSymmetryAxis(DrawingGuideConfig())
        val edited = DrawingGuideConfig(mode = GuideMode.SYMMETRY, symmetryCenterX = 0.6f, symmetryRotationDeg = 90f)
        session.commitSymmetryAxis()
        assertTrue(session.finishPreview(session.beginCancellation()))
        assertSame(edited, session.cancelSymmetryAxis(edited))
        session.captureSymmetryAxis(edited)
        assertEquals(edited, session.cancelSymmetryAxis(edited.copy(symmetryRotationDeg = 45f)))
    }

    @Test
    fun `enabling symmetry mid transform restores its prior geometry and document reset drops the snapshot`() {
        val session = TransformSessionState()
        val initial = DrawingGuideConfig(symmetryCenterY = 0.75f)
        val enabled = initial.copy(mode = GuideMode.SYMMETRY)
        session.captureSymmetryAxis(initial)
        assertEquals(enabled, session.cancelSymmetryAxis(enabled.copy(symmetryCenterY = 0.2f)))
        session.captureSymmetryAxis(enabled)
        session.resetForDocument()
        val next = DrawingGuideConfig()
        assertSame(next, session.cancelSymmetryAxis(next))
    }

    @Test
    fun `cut and copy forbid merging before the canvas obtains its preview and until confirmation finishes`() {
        for (copy in listOf(false, true)) {
            val session = TransformSessionState()
            val before = session.previewGeneration
            assertFalse(session.blocksLayerMerge)
            session.begin(copyOnly = copy, selectionPending = true)
            assertNotEquals(before, session.previewGeneration)
            assertFalse(session.blocksHistory)
            assertTrue(session.blocksLayerMerge)
            val preview = session.beginPreviewOperation()
            assertTrue(session.blocksLayerMerge)
            val commit = session.beginPreviewOperation()
            assertFalse(session.finishPreview(preview))
            assertTrue(session.blocksLayerMerge)
            assertTrue(session.finishPreview(commit))
            assertFalse(session.blocksLayerMerge)
        }
    }

    @Test
    fun `merge stays blocked through cancellation and preview restart but not after final cancellation`() {
        val session = TransformSessionState()
        session.begin(copyOnly = false, selectionPending = true)
        val cancelling = session.beginCancellation()
        assertTrue(session.blocksLayerMerge)
        assertTrue(session.finishPreview(cancelling, resetCopyOnly = false))
        assertTrue(session.blocksLayerMerge)
        session.beginPreviewOperation()
        val last = session.beginCancellation()
        assertTrue(session.blocksLayerMerge)
        assertTrue(session.finishPreview(last))
        assertFalse(session.blocksLayerMerge)
    }

    @Test
    fun `normal transforms block merge and a document reset drops pending import protection`() {
        val session = TransformSessionState()
        val preview = session.beginPreviewOperation()
        assertTrue(session.blocksLayerMerge)
        assertTrue(session.finishPreview(preview))
        assertFalse(session.blocksLayerMerge)
        session.importPending = true
        assertTrue(session.blocksLayerMerge)
        session.resetForDocument()
        assertFalse(session.blocksLayerMerge)
    }

    @Test
    fun `late cancellation cannot clear a new paste or unblock its preview`() {
        val session = TransformSessionState()
        val old = session.beginCancellation()
        assertTrue(session.blocksHistory)
        session.begin(copyOnly = true, selectionPending = true)
        val bounds = intArrayOf(-200, -300, 10, 20)
        session.previewArea = bounds
        session.clipboardBounds = bounds
        val current = session.beginPreviewOperation()

        assertFalse(session.finishPreview(old))
        assertTrue(session.copyOnly)
        assertTrue(session.selectionPending)
        assertTrue(session.blocksHistory)
        assertSame(bounds, session.clipboardBounds)
        assertSame(bounds, session.previewArea)
        assertTrue(session.finishPreview(current))
        assertFalse(session.blocksHistory)
        assertFalse(session.selectionPending)
        assertFalse(session.copyOnly)
        assertNull(session.clipboardBounds)
        assertNull(session.previewArea)
    }

    @Test
    fun `reset preserves copy options and the next preview remains blocked`() {
        val session = TransformSessionState()
        session.begin(copyOnly = true, selectionPending = true)
        val old = session.beginCancellation()
        assertTrue(session.finishPreview(old, resetCopyOnly = false))
        assertTrue(session.copyOnly)
        assertTrue(session.selectionPending)
        val cancelling = session.beginCancellation()
        session.beginPreviewOperation()
        assertFalse(session.finishPreview(cancelling, resetCopyOnly = false))
        assertTrue(session.blocksHistory)
    }

    @Test
    fun `selection stash cleanup is idempotent and covers redo only state`() {
        val session = TransformSessionState()
        assertFalse(session.discardSelectionHistory())
        session.canRedoSelection = true
        assertTrue(session.discardSelectionHistory())
        session.markSelectionStashed()
        assertTrue(session.transientSelectionPending)
        assertTrue(session.canUndoSelection)
        assertFalse(session.canRedoSelection)
        assertTrue(session.discardSelectionHistory())
        assertFalse(session.discardSelectionHistory())
    }

    @Test
    fun `disposing a replaced canvas leaves both current callbacks intact`() {
        val session = TransformSessionState()
        val first = {}
        val next = {}
        session.bindHooks(first) { false }
        session.bindHooks(next) { true }
        session.unbindHooks(first)
        assertSame(next, session.cancelHook)
        assertTrue(session.undoHook?.invoke() == true)
        session.unbindHooks(next)
        assertNull(session.cancelHook)
        assertNull(session.undoHook)
    }

    @Test
    fun `document reset invalidates late previews without disconnecting the canvas`() {
        val session = TransformSessionState()
        val cancel = {}
        var resets = 0
        session.bindHooks(cancel, onDocumentReset = { resets++ }) { false }
        session.begin(copyOnly = true, selectionPending = true)
        val old = session.beginPreviewOperation()
        session.markSelectionStashed()
        session.importPending = true
        session.clipboardBounds = intArrayOf(1, 2, 3, 4)
        session.previewArea = intArrayOf(-50, -60, 40, 50)
        session.puppetSolvePending = true
        session.resetForDocument()
        assertFalse(session.blocksHistory)
        assertFalse(session.copyOnly)
        assertFalse(session.selectionPending)
        assertFalse(session.importPending)
        assertFalse(session.puppetSolvePending)
        assertFalse(session.discardSelectionHistory())
        assertNull(session.clipboardBounds)
        assertNull(session.previewArea)
        assertSame(cancel, session.cancelHook)
        assertEquals(1, resets)
        session.unbindHooks(cancel)
        session.resetForDocument()
        assertEquals(1, resets)
        assertFalse(session.finishPreview(old))
    }
}
