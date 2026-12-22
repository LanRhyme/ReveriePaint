// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import com.reverie.paint.model.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceClipTest {
    @Test fun windowClipsShareCanvasOriginAndNeverStealLegacyOwnership() {
        val tracker = UiPanelOcclusionTracker()
        val slot = UiPanelSlot.TOP_BAR
        tracker.update(slot, tracker.nextToken(), 120f, 90f, 200f, 140f)
        val a = tracker.nextToken()
        val rect = UiClipSnapshot.copyOf(floatArrayOf(210f, 70f, 280f, 105f), 1, 1)
        tracker.updateWorkspace(a, rect, 100f, 50f)
        val first = tracker.snapshot()
        assertEquals(2, first.count)
        assertTrue(first.contains(30f, 50f))
        assertTrue(first.contains(130f, 30f))
        assertTrue(tracker.hitTest(220f, 90f))
        assertTrue(tracker.intersects(220f, 70f, 221f, 71f))
        assertTrue(first.slotOrdinal(1) >= UiPanelSlot.COUNT)
        val b = tracker.nextToken()
        tracker.updateWorkspace(b, rect, 100f, 50f)
        tracker.clearWorkspace(a)
        assertSame(first, tracker.snapshot())
        tracker.updateWorkspace(b, rect, 200f, 50f)
        assertFalse(tracker.snapshot().contains(130f, 30f))
        tracker.clearWorkspace(b)
        assertEquals(1, tracker.snapshot().count)
        assertTrue(tracker.snapshot().contains(130f, 105f))
    }

    @Test fun boundedSnapshotAndReset() {
        val tracker = UiPanelOcclusionTracker()
        val n = MAX_WORKSPACE_CLIPS
        val rects = FloatArray(4 * (n + 1)) { it.toFloat() }
        val owner = tracker.nextToken()
        tracker.updateWorkspace(owner, UiClipSnapshot.copyOf(rects, n, n), 0f, 0f)
        assertEquals(n, tracker.snapshot().count)
        assertThrows(IllegalArgumentException::class.java) {
            tracker.updateWorkspace(owner, UiClipSnapshot.copyOf(rects, n + 1, n + 1), 0f, 0f)
        }
        tracker.reset()
        assertTrue(tracker.snapshot().isEmpty)
    }
}
