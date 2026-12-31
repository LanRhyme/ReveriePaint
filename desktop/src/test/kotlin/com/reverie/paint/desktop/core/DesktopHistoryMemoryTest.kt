// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.document.NodeAction
import kotlin.test.*

class DesktopHistoryMemoryTest {
    private val red = 0xffff0000.toInt()

    @AfterTest fun close() = Core.closeDocument()

    @Test fun resizingCopiesWithSharedTilesKeepsThePreviousEdit() {
        if (Core.hasKritaBrushes()) return // Krita owns its storage and uses the logical pixel budget.
        assertTrue(Core.newDocument(1024, 1024, 0))
        assertTrue(Core.fill(0, 0, red))
        // 128 MiB of logical paint planes, but only one tile per copy was detached.
        repeat(31) {
            assertTrue(Core.duplicateLayer(0, "Copy $it"))
            assertTrue(Core.beginStroke(8f, 8f, 1f, -1, 4f, Core.ROUND))
            assertTrue(Core.endStroke())
        }
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertTrue(Core.clearUndoHistory(Core.info().undoCount, 0))
        val initial = Core.info()
        assertTrue(Core.renameLayer(0, "Source"))
        assertTrue(Core.resizeCanvas(65, 67, 0, 0))
        assertEquals(2, Core.info().undoCount)
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertEquals(initial.copy(redoCount = 2), Core.info())
    }

    @Test fun clearingAfterACropPreservesTheFrameAndAllowsPaintingAndGrowingAgain() {
        assertTrue(Core.newDocument(257, 259, 0))
        assertTrue(Core.fill(0, 0, red))
        assertTrue(Core.editNode(0, NodeAction.AddMask))
        assertTrue(Core.resizeCanvas(65, 67, 0, 0))
        assertTrue(Core.renameLayer(0, "Temporary"))
        assertTrue(Core.undo())
        fun frame() = ByteArray(65 * 67 * 4).also { assertTrue(Core.renderFrame(it)) }
        val before = Core.info()
        val pixels = frame()
        assertTrue(Core.clearUndoHistory(before.undoCount, before.redoCount))
        assertEquals(before.copy(undoCount = 0, redoCount = 0), Core.info())
        assertContentEquals(pixels, frame())
        assertEquals(red, Core.pick(64, 66))
        assertTrue(Core.beginStroke(64.5f, 66.5f, 1f, 0xff000000.toInt(), 6f, Core.ROUND))
        assertTrue(Core.endStroke())
        assertEquals(0, Core.pick(64, 66))
        assertTrue(Core.resizeCanvas(129, 131, 0, 0))
        assertTrue(Core.undo())
        assertTrue(Core.undo())
        assertContentEquals(pixels, frame())
        assertTrue(Core.redo())
        assertTrue(Core.redo())
        assertEquals(0, Core.pick(64, 66))
    }
}
