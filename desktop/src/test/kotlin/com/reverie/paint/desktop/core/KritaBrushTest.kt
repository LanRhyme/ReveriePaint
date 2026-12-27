// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class KritaBrushTest {
    @AfterTest
    fun close() = Core.closeDocument()

    private fun start(kind: Int, ratio: Float = 1f, erase: Boolean = false, angle: Float = 0f) =
        Core.beginKritaStroke(32f, 32f, 1f, -1, 40f, kind, ratio, .8f, .12f, angle, erase, floatArrayOf())

    @Test
    fun capabilityMatchesPackageAndInvalidMasksDoNotStartAStroke() {
        assertEquals(System.getProperty("reverie.test.krita").toBoolean(), Core.hasKritaBrushes())
        assertTrue(Core.newDocument(64, 64, 0))
        assertFalse(start(-1))
        assertFalse(start(3))
        assertFalse(start(0, Float.NaN))
        if (!Core.hasKritaBrushes()) assertFalse(start(0))
        assertFalse(Core.info().canUndo)
    }

    @Test
    fun masksRenderThroughTheSamePreviewHistoryAndEraser() {
        if (!Core.hasKritaBrushes()) return
        assertTrue(Core.newDocument(64, 64, 0))
        fun alpha(x: Int, y: Int) = Core.pick(x, y) ushr 24
        for (shape in 0..2) {
            assertTrue(start(shape))
            assertTrue(Core.endStroke())
            assertTrue(alpha(32, 32) > 245)
            assertEquals(0, alpha(8, 8))
            assertEquals(shape == 1, alpha(47, 47) > 0)
            assertTrue(Core.undo())
            assertEquals(0, alpha(32, 32))
        }
        assertTrue(start(0, .25f, angle = 90f))
        assertTrue(Core.endStroke())
        assertEquals(0, alpha(43, 32))
        assertTrue(alpha(32, 43) > 0)
        assertTrue(start(1, erase = true))
        assertTrue(Core.endStroke())
        assertEquals(0, alpha(32, 32))
        assertTrue(Core.undo())
        assertTrue(alpha(32, 32) > 245)
        assertTrue(start(1))
        Core.cancelStroke()
        assertEquals(0, alpha(43, 32))
    }
}
