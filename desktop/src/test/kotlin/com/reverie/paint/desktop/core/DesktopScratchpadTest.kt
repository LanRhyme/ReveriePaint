// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopScratchpadTest {
    private val points = floatArrayOf(10f, 9f, .7f, 22f, 15f, 1f)
    private val pixels = ByteArray(40 * 30 * 4)
    private var brush = Core.ROUND

    @AfterTest fun close() = Core.closeDocument()

    private fun run(op: Int, count: Int = 0, width: Int = 40, output: ByteArray = pixels) =
        Core.processScratchpad(
            op, width, 30, points, count, brush, 0xff1188ff.toInt(), 6f,
            1f, 0f, .1f, 0, 1f, .7f, output,
        )

    @Test fun documentPixelsSelectionAndRedoAreIsolatedFromPreviewEdits() {
        assertTrue(Core.newDocument(6, 5, 0))
        assertTrue(Core.fill(1, 1, 0xffaa6611.toInt()))
        assertTrue(Core.addLayer("test"))
        assertTrue(Core.undo())
        assertTrue(Core.setSelection(1, 1, 3, 2))
        val before = Core.info()
        assertTrue(before.canRedo)
        val doc = IntArray(30)
        assertTrue(Core.render(doc))
        assertEquals(2, run(Core.SCRATCH_BEGIN, 1))
        assertEquals(before, Core.info())
        assertEquals(1, run(Core.SCRATCH_END, 2))
        assertTrue(pixels.any { it != 0.toByte() })
        val painted = pixels.copyOf()
        assertEquals(2, run(Core.SCRATCH_BEGIN, 1))
        assertEquals(1, run(Core.SCRATCH_CANCEL))
        assertContentEquals(painted, pixels)
        assertEquals(0, run(Core.SCRATCH_UNDO))
        assertTrue(pixels.all { it == 0.toByte() })
        assertEquals(0, run(Core.SCRATCH_CLEAR))
        assertEquals(before, Core.info())
        assertContentEquals(doc, IntArray(30).also { assertTrue(Core.render(it)) })
        assertTrue(Core.redo())
    }

    @Test fun truncatingThePreviewHistoryDoesNotHideRetainedInk() {
        assertTrue(Core.newDocument(6, 5, 0))
        repeat(17) { i ->
            points[0] = 1.5f + i * 2
            assertEquals(2, run(Core.SCRATCH_BEGIN, 1))
            assertEquals(1, run(Core.SCRATCH_END))
        }
        repeat(15) { assertEquals(1, run(Core.SCRATCH_UNDO)) }
        assertEquals(4, run(Core.SCRATCH_UNDO))
        assertTrue(pixels.any { it != 0.toByte() })
        assertFalse(Core.info().canUndo)
    }

    @Test fun invalidBatchesDoNotStartStrokesOrWriteOutsideTheTransfer() {
        assertTrue(Core.newDocument(8, 9))
        assertEquals(-1, run(Core.SCRATCH_BEGIN, 3))
        assertEquals(-1, run(Core.SCRATCH_BEGIN, 1, width = 0))
        assertEquals(-1, run(Core.SCRATCH_BEGIN, 1, output = ByteArray(12)))
        assertEquals(-1, run(Core.SCRATCH_END))
        assertEquals(2, run(Core.SCRATCH_BEGIN, 2))
        assertEquals(0, run(Core.SCRATCH_CLEAR))
        assertEquals(-1, run(Core.SCRATCH_MOVE, 1))
        assertFalse(Core.info().canUndo)
    }

    @Test fun timedScratchDabsStayIsolatedFromDocumentHistory() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(40, 30, 0))
        assertNotNull(Core.loadKritaPreset("Basic_circle.kpp"))
        val before = Core.info()
        assertTrue(Core.setPresetDynamics("mask=-1\n@Airbrush=1\n@AirbrushRate=50\n@PaintingMode=1"))
        fun hold(op: Int, elapsed: Int) = Core.processScratchpad(
            op, 40, 30, points, 1, Core.SCRATCH_PRESET, -1, 15f,
            .1f, 0f, .1f, 0, 1f, .7f, pixels, intArrayOf(elapsed),
        )
        assertEquals(2, hold(Core.SCRATCH_BEGIN, 0))
        val first = pixels.copyOf()
        assertEquals(2, hold(Core.SCRATCH_MOVE, 100))
        assertFalse(first.contentEquals(pixels))
        assertEquals(0, run(Core.SCRATCH_CANCEL))
        assertEquals(before, Core.info())
    }

    @Test fun realKritaPresetStrokesCanBeRepeatedAndClearedWithoutChangingTheActiveBrush() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(40, 30, 0))
        assertNotNull(Core.loadKritaPreset("Basic_circle.kpp"))
        val before = Core.info()
        brush = Core.SCRATCH_PRESET
        repeat(2) {
            assertEquals(2, run(Core.SCRATCH_BEGIN, 2))
            assertEquals(1, run(Core.SCRATCH_END))
            assertTrue(pixels.any { it != 0.toByte() })
            assertEquals(0, run(Core.SCRATCH_CLEAR))
        }
        assertEquals(before, Core.info())
        assertTrue(Core.beginPresetStroke(5f, 6f, 1f, -1, 8f, 1f, 0f, .1f, false, floatArrayOf()))
        assertTrue(Core.endStroke())
        assertTrue(Core.info().canUndo)
    }
}
