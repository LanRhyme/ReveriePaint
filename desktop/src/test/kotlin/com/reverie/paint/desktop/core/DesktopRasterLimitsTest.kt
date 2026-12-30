// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.files.FileError
import com.reverie.paint.desktop.files.FileFailure
import com.reverie.paint.desktop.files.archiveCodec
import com.reverie.paint.desktop.files.checkCanvas
import com.reverie.paint.desktop.maxCanvasLayers
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopRasterLimitsTest {
    private val gib = 1L shl 30

    @Test fun layerAndSingleImageBudgetsScaleWithMemoryAndRespectSmallerHeapAndPhysicalBounds() {
        val low = desktopRasterLimitsFor(gib, 4 * gib)
        val mid = desktopRasterLimitsFor(2 * gib, 8 * gib)
        val high = desktopRasterLimitsFor(4 * gib, 16 * gib)
        assertEquals(5, low.planeLimit(4096, 4096))
        assertEquals(15, mid.planeLimit(4096, 4096))
        assertEquals(32, high.planeLimit(4096, 4096))
        assertEquals(0, low.planeLimit(4961, 7016))
        assertTrue(mid.planeLimit(4961, 7016) >= 2)
        assertTrue(high.planeLimit(8192, 8192) >= 2)
        assertEquals(low, desktopRasterLimitsFor(12 * gib, 4 * gib))
        assertEquals(low, desktopRasterLimitsFor(gib, 16 * gib))
        assertEquals(mid, desktopRasterLimitsFor(2 * gib, null))
        assertEquals(mid, desktopRasterLimitsFor(2 * gib, -1))
        assertEquals(0, desktopRasterLimitsFor(512L shl 20, null).planeLimit(4096, 4096))
        assertEquals(512 shl 20, desktopRasterLimitsFor(Long.MAX_VALUE, null).maxTotalPixels)
        assertFailsWith<IllegalArgumentException> { desktopRasterLimitsFor(0, null) }
    }

    @Test fun transferBudgetCoversLayersSelectionsAndDecodeScratchTogether() {
        for (heap in listOf(128L shl 20, 512L shl 20, gib, 2 * gib, 4 * gib, 32 * gib)) {
            val limits = desktopRasterLimitsFor(heap, null)
            val entries = limits.nativePixelLimits()
            assertEquals(limits.maxLayers + 1, entries.size)
            assertEquals(limits.maxTotalPixels, entries.first())
            for (count in 1..limits.maxLayers) {
                val pixels = entries[count].toLong()
                assertTrue(pixels <= entries[count - 1])
                assertTrue(pixels * count <= limits.maxTotalPixels)
                assertTrue(pixels * (20L + 4L * count + minOf(count, Core.MAX_STORED_SELECTIONS)) <= heap / 4 * 3)
            }
            for (w in listOf(Int.MIN_VALUE, -1, 0, 8, 2048, 3508, 4096, 5620, 8192, 8193, Int.MAX_VALUE)) {
                for (h in listOf(0, 8, 2048, 2480, 4096, 8192, Int.MAX_VALUE)) {
                    val limit = limits.planeLimit(w, h)
                    assertFalse(limits.fits(w, h, limit + 1))
                    if (limit > 0) {
                        assertTrue(limit >= 2)
                        assertTrue(limits.fits(w, h, limit))
                    }
                }
            }
        }
    }

    @Test fun transparentNewCanvasReachesTheRuntimeBudgetAtFullWidth() {
        val limits = desktopRasterLimits
        val width = limits.maxSide
        val height = limits.maxPixels / width
        checkCanvas(width, height, 2)
        try {
            assertTrue(Core.newDocument(width, height, 0))
            val before = Core.info()
            assertEquals(width to height, before.width to before.height)
            assertFalse(Core.newDocument(width, height + 1, 0))
            assertEquals(before, Core.info())
        } finally {
            Core.closeDocument()
        }
    }

    @Test fun creationEngineAndArchiveAgreeAtTheLastAndFirstRejectedLayer() {
        val limits = desktopRasterLimits
        assertSame(limits, archiveCodec.limits)
        val edge = listOf(2048, 1024, 512, 128).first { limits.fits(it, it, 4) }
        val limit = maxCanvasLayers(edge, edge)
        checkCanvas(edge, edge, limit)
        assertEquals(FileError.LIMIT, assertFailsWith<FileFailure> { checkCanvas(edge, edge, limit + 1) }.issue)
        if (limit < Core.MAX_STORED_SELECTIONS) {
            checkCanvas(edge, edge, limit, limit)
            assertFailsWith<FileFailure> { checkCanvas(edge, edge, limit, limit + 1) }
        }
        try {
            assertTrue(Core.newDocument(edge, edge))
            repeat(limit - 2) { assertTrue(Core.addLayer("Paint $it")) }
            val before = Core.info()
            assertEquals(limit, before.layers.size)
            assertFalse(Core.addLayer("Over budget"))
            assertEquals(before, Core.info())
            assertTrue(Core.undo())
            assertEquals(limit - 1, Core.info().layers.size)
            assertTrue(Core.redo())
            assertEquals(limit, Core.info().layers.size)
        } finally {
            Core.closeDocument()
        }
    }
}
