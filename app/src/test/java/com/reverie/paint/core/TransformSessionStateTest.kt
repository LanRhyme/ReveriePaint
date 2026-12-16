/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.*
import org.junit.Test

class TransformSessionStateTest {
    @Test
    fun `late cancellation cannot clear a new paste or unblock its preview`() {
        val session = TransformSessionState()
        val old = session.beginCancellation()
        assertTrue(session.blocksHistory)
        session.begin(copyOnly = true, selectionPending = true)
        val bounds = intArrayOf(1, 2, 3, 4)
        session.clipboardBounds = bounds
        val current = session.beginPreviewOperation()

        assertFalse(session.finishPreview(old))
        assertTrue(session.copyOnly)
        assertTrue(session.selectionPending)
        assertTrue(session.blocksHistory)
        assertSame(bounds, session.clipboardBounds)
        assertTrue(session.finishPreview(current))
        assertFalse(session.blocksHistory)
        assertFalse(session.selectionPending)
        assertFalse(session.copyOnly)
        assertNull(session.clipboardBounds)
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
        session.puppetSolvePending = true
        session.resetForDocument()
        assertFalse(session.blocksHistory)
        assertFalse(session.copyOnly)
        assertFalse(session.selectionPending)
        assertFalse(session.importPending)
        assertFalse(session.puppetSolvePending)
        assertFalse(session.discardSelectionHistory())
        assertNull(session.clipboardBounds)
        assertSame(cancel, session.cancelHook)
        assertEquals(1, resets)
        session.unbindHooks(cancel)
        session.resetForDocument()
        assertEquals(1, resets)
        assertFalse(session.finishPreview(old))
    }
}
