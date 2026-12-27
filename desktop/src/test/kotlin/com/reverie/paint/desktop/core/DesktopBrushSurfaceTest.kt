// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopBrushSurfaceTest {
    @AfterTest fun close() = Core.closeDocument()

    private fun configure(
        pattern: ByteArray? = null, mask: ByteArray? = null, mode: Int = 0, angle: Float = 0f, scale: Float = 1f,
        step: Float = 1f,
    ) = Core.configureRasterSurface(
        pattern?.size ?: 0, if (pattern == null) 0 else 1, pattern, scale,
        mask?.size ?: 0, if (mask == null) 0 else 1, mask, 1f, step, angle, mode,
    )

    private fun alpha(): List<Int> {
        val info = Core.info()
        return IntArray(info.width * info.height).also { assertTrue(Core.render(it)) }.map { it ushr 24 }
    }

    private fun draw(key: Long, x: Float = 1.5f, size: Float = 3f) =
        Core.beginStroke(x, .5f, 1f, -1, size, Core.ROUND, surface = key)

    @Test fun immutableSecondaryDabsContinueThroughBatchesAndRecomputeOverTheBase() {
        assertTrue(Core.newDocument(9, 1, 0))
        val data = byteArrayOf(0, -128, -1)
        val key = configure(mask = data)
        data.fill(0)
        assertTrue(draw(key))
        assertEquals(listOf(0, 128, 255) + List(6) { 0 }, alpha())
        for (i in 2..7) assertTrue(Core.moveStroke(floatArrayOf(i + .5f, .5f, 1f), 1))
        val expected = List(3) { listOf(0, 128, 255) }.flatten()
        assertEquals(expected, alpha())
        assertTrue(Core.endStroke())
        assertEquals(expected, alpha())
        assertTrue(Core.undo())
        assertEquals(List(9) { 0 }, alpha())
        assertTrue(draw(key))
        Core.cancelStroke()
        assertTrue(draw(configure(mask = byteArrayOf(-1, 0, 0))))
        assertTrue(Core.endStroke())
        assertEquals(listOf(255) + List(8) { 0 }, alpha())
    }

    @Test fun patternIsAnchoredToTheDocumentAndWrapsAcrossSelectionAndEraserStrokes() {
        assertTrue(Core.newDocument(8, 1, 0))
        val key = configure(pattern = byteArrayOf(-1, 0))
        assertTrue(Core.setSelection(1, 0, 6, 1))
        assertTrue(draw(key, 3.5f, 16f))
        assertTrue(Core.endStroke())
        assertEquals(listOf(0, 0, 255, 0, 255, 0, 255, 0), alpha())
        assertTrue(Core.beginStroke(4f, .5f, 1f, -1, 16f, Core.ERASER, surface = key))
        assertTrue(Core.endStroke())
        assertEquals(List(8) { 0 }, alpha())
        assertTrue(draw(configure(byteArrayOf(-1, 0), scale = 2f), .5f, 16f))
        assertTrue(Core.endStroke())
        assertEquals(listOf(0, 191, 64, 64, 191, 191, 64, 0), alpha())
    }

    @Test fun secondaryStampTracksReflectionsRotationAndSampledPrimaryTips() {
        assertTrue(Core.newDocument(6, 1, 0))
        val key = configure(mask = byteArrayOf(0, 64, -1))
        val copies = floatArrayOf(-1f, 0f, 6f, 0f, 1f, 0f)
        assertTrue(Core.beginSymmetricStroke(1.5f, .5f, 1f, -1, 3f, Core.ROUND, copies, key))
        assertTrue(Core.endStroke())
        assertEquals(listOf(0, 64, 255, 255, 64, 0), alpha())
        assertTrue(Core.undo())
        assertTrue(Core.beginStampStroke(
            1.5f, .5f, 1f, -1, 3f, 1, 1, byteArrayOf(-128), .5f, 90f, false, copies, key,
        ))
        assertEquals(listOf(0, 32, 128, 128, 32, 0), alpha())
        Core.cancelStroke()
        assertTrue(Core.newDocument(1, 3, 0))
        val rotated = configure(mask = byteArrayOf(0, 64, -1), angle = 90f)
        assertTrue(Core.beginStroke(.5f, 1.5f, 1f, -1, 3f, Core.ROUND, surface = rotated))
        assertEquals(listOf(0, 64, 255), alpha())
    }

    @Test fun scratchAndCanvasUseTheSameTextureAndMaskWithoutSharingUndo() {
        assertTrue(Core.newDocument(6, 1, 0))
        val key = configure(byteArrayOf(-1, -128), byteArrayOf(-1, 64, 0))
        val bytes = ByteArray(24)
        val points = floatArrayOf(1.5f, .5f, 1f, 4.5f, .5f, 1f)
        fun trial(action: Int, samples: Int) = Core.processScratchpad(
            action, 6, 1, points, samples, Core.ROUND, -1, 3f, 1f, 0f, .1f, 0, 1f, 1f, bytes,
            surface = if (action == Core.SCRATCH_BEGIN) key else 0,
        )
        assertEquals(2, trial(Core.SCRATCH_BEGIN, 2))
        assertEquals(1, trial(Core.SCRATCH_END, 0))
        assertFalse(Core.info().canUndo)
        val preview = List(6) { bytes[it * 4 + 3].toInt() and 255 }
        assertEquals(listOf(255, 32, 0, 128, 64, 0), preview)
        assertTrue(draw(key))
        assertTrue(Core.moveStroke(points, 2))
        assertTrue(Core.endStroke())
        assertEquals(0, trial(Core.SCRATCH_UNDO, 0))
        assertEquals(preview, alpha())
    }

    @Test fun invalidOrStaleSurfaceCannotLeakIntoAnUnrelatedStroke() {
        assertTrue(Core.newDocument(3, 1, 0))
        val stale = configure(byteArrayOf(0))
        assertNotEquals(0L, stale)
        val current = configure(mask = byteArrayOf(-1))
        assertNotEquals(stale, current)
        assertFalse(draw(stale))
        assertEquals(0L, configure(mask = byteArrayOf(0), step = 0f))
        assertEquals(0L, configure(pattern = byteArrayOf(0), scale = Float.NaN))
        assertEquals(0L, configure(mask = ByteArray(513)))
        assertEquals(0L, Core.configureRasterSurface(2, 2, byteArrayOf(0), 1f, 0, 0, null, 1f, 1f, 0f, 0))
        assertTrue(draw(current))
        Core.cancelStroke()
        assertTrue(draw(0))
        assertTrue(Core.endStroke())
        assertEquals(List(3) { 255 }, alpha())
    }

    @Test fun secondaryBlendModesModifyCoverageButNeverPaintOutsideThePrimary() {
        assertTrue(Core.newDocument(3, 1, 0))
        val expected = listOf(32, 64, 65, 171, 0, 192, 0, 0, 2, 64)
        for ((mode, value) in expected.withIndex()) {
            val key = configure(mask = byteArrayOf(64), mode = mode)
            assertNotEquals(0L, key)
            assertTrue(Core.beginStampStroke(
                1.5f, .5f, 1f, -1, 3f, 3, 1, byteArrayOf(0, -128, 0), .5f, 0f, false, floatArrayOf(), key,
            ))
            assertEquals(listOf(0, value, 0), alpha(), "Mask blend $mode")
            Core.cancelStroke()
        }
    }
}
