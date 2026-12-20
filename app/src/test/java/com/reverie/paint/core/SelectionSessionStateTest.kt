/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.reverie.paint.core

import org.junit.Assert.*
import org.junit.Test

class SelectionSessionStateTest {
    @Test fun `mixed lasso undoes one complete gesture each time`() {
        val state = SelectionSessionState()
        state.appendPoint(1 to 2)
        val stroke = mutableListOf(3 to 4, 5 to 6)
        state.appendSegment(stroke)
        stroke.clear()
        state.appendSegment(emptyList())
        assertEquals(listOf(1, 2), state.segmentCounts)
        assertEquals(listOf(1 to 2, 3 to 4, 5 to 6), state.points)
        assertTrue(state.undoSegment())
        assertEquals(listOf(1 to 2), state.points)
        assertEquals(listOf(1), state.segmentCounts)
        assertTrue(state.undoSegment())
        assertFalse(state.undoSegment())
        assertTrue(state.points.isEmpty())
    }

    @Test fun `cancelling lasso preserves stored selections until document reset`() {
        val state = SelectionSessionState()
        state.saved = listOf(SavedSelectionUiItem("1", "saved"))
        state.appendPoint(2 to 3)
        state.clearLasso()
        assertFalse(state.undoSegment())
        assertEquals(1, state.saved.size)
        state.appendSegment(listOf(1 to 2, 2 to 3))
        state.reset()
        assertTrue(state.saved.isEmpty())
        assertTrue(state.segmentCounts.isEmpty())
        assertTrue(state.points.isEmpty())
        assertFalse(state.undoSegment())
    }

    @Test fun `missing bitmap preserves an active selection until explicitly cleared`() {
        val state = SelectionSessionState()
        state.overlay = SelectionOverlay(null, null)
        assertTrue(state.overlay != null)
        assertTrue(state.overlay?.bitmap == null)
        state.reset()
        assertTrue(state.overlay == null)
    }
}
