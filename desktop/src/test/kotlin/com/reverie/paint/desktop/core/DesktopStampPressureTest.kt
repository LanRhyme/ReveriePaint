// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.test.*

class DesktopStampPressureTest {
    @AfterTest fun close() = Core.closeDocument()

    private val tip = byteArrayOf(-1)
    private val copies = floatArrayOf()

    private fun tap(
        size: Float, opacity: Float, flow: Float, pressure: Float = .25f, surface: Long = 0,
    ) = Core.beginStampStroke(
        4.5f, .5f, pressure, -1, 8f, 1, 1, tip, .125f, 0f, false, copies, surface,
        sizeMinimum = size, opacityMinimum = opacity, flowMinimum = flow,
    )

    private fun alpha(x: Int) = Core.pick(x, 0) ushr 24

    @Test fun tapAppliesIndependentFloorsAndDoesNotChangeTheNextTipOrTheSecondaryMask() {
        assertTrue(Core.newDocument(10, 1, 0))
        // At quarter pressure the 8 px stamp becomes 5 px, with opacity 112 and flow 62.5%.
        assertTrue(tap(.5f, .25f, .5f))
        assertEquals(List(10) { if (it in 2..6) 70 else 0 }, List(10, ::alpha))
        Core.cancelStroke()
        assertTrue(tap(1f, 1f, 1f))
        assertEquals(255, alpha(2))
        Core.cancelStroke()
        val mask = Core.configureRasterSurface(0, 0, null, 1f, 1, 1, tip, 1f, .2f, 0f, 0)
        assertTrue(mask > 0)
        assertTrue(tap(1f, 1f, 1f, surface = mask))
        assertEquals(128, alpha(4))
        assertEquals(0, alpha(2))
        Core.cancelStroke()
        assertTrue(Core.beginStampStroke(4.5f, .5f, .25f, -1, 8f, 1, 1, tip, .125f, 0f, false, copies))
        assertEquals(128, alpha(4))
        assertEquals(0, alpha(2))
        Core.cancelStroke()
        assertTrue(tap(1f, 1f, 1f, pressure = 0f))
        assertTrue(Core.endStroke())
        assertFalse(Core.info().canUndo)
    }

    @Test fun overlappingDabsBuildFlowWithoutBypassingPressureOpacity() {
        assertTrue(Core.newDocument(10, 1, 0))
        fun overlap(opacity: Float, flow: Float): List<Int> {
            assertTrue(tap(1f, opacity, flow, pressure = .5f))
            val first = alpha(4)
            assertTrue(Core.moveStroke(floatArrayOf(4.5f, .5f, .5f), 1))
            assertEquals(first, alpha(4))
            assertTrue(Core.moveStroke(floatArrayOf(5.5f, .5f, .5f), 1))
            return listOf(first, alpha(4)).also { Core.cancelStroke() }
        }
        assertEquals(listOf(128, 128), overlap(0f, 1f))
        assertEquals(listOf(128, 192), overlap(1f, 0f))
        assertTrue(Core.setBrushFlow(.5f))
        assertEquals(listOf(64, 96), overlap(0f, 1f))
        assertEquals(listOf(32, 56), overlap(0f, 0f))
    }

    @Test fun sparsePressureRampMatchesScratchBatchAndCommittedPixels() {
        val width = 14
        val out = ByteArray(width * 4)
        val ink = 0x80ffffff.toInt()
        val points = floatArrayOf(2.5f, .5f, 0f, 10.5f, .5f, 1f)
        assertTrue(Core.newDocument(width, 1, 0))
        fun scratch(op: Int, count: Int) = Core.processScratchpad(
            op, width, 1, points, count, Core.SCRATCH_STAMP, ink, 4f, .5f, 0f, 1f, 0, 1f, 1f, out,
            stampWidth = 1, stampHeight = 1, stampMask = tip,
            sizeMinimum = .5f, opacityMinimum = .5f, flowMinimum = .25f,
        )
        assertEquals(2, scratch(Core.SCRATCH_BEGIN, 2))
        val preview = List(width) { out[4 * it + 3].toInt() and 255 }
        assertEquals(0, preview[2])
        assertEquals(30, preview[6])
        assertEquals(64, preview[10])
        assertEquals(1, scratch(Core.SCRATCH_END, 0))
        assertEquals(preview, List(width) { out[4 * it + 3].toInt() and 255 })
        assertFalse(Core.info().canUndo)
        // Only the begin batch knows the stamp in DesktopScratchpad.
        assertEquals(0, scratch(Core.SCRATCH_UNDO, 0))
        assertEquals(2, scratch(Core.SCRATCH_BEGIN, 1))
        fun resume(op: Int, count: Int) = Core.processScratchpad(
            op, width, 1, points.copyOfRange(3, 6), count, Core.ROUND, -1, 1f, 1f, 0f, 1f, 0, 1f, 1f, out,
        )
        assertEquals(2, resume(Core.SCRATCH_MOVE, 1))
        assertEquals(preview, List(width) { out[4 * it + 3].toInt() and 255 })
        assertEquals(0, resume(Core.SCRATCH_CANCEL, 0))
        assertTrue(out.all { it == 0.toByte() })

        assertTrue(Core.setBrushFlow(.5f))
        assertTrue(Core.beginStampStroke(
            2.5f, .5f, 0f, ink, 4f, 1, 1, tip, 1f, 0f, false, copies,
            sizeMinimum = .5f, opacityMinimum = .5f, flowMinimum = .25f,
        ))
        assertTrue(Core.moveStroke(floatArrayOf(6.5f, .5f, .5f), 1))
        assertTrue(Core.moveStroke(floatArrayOf(10.5f, .5f, 1f), 1))
        assertEquals(preview, List(width, ::alpha))
        assertTrue(Core.endStroke())
        assertEquals(preview, List(width, ::alpha))
        assertTrue(Core.undo())
        assertEquals(List(width) { 0 }, List(width, ::alpha))
    }

    @Test fun pressureTextureUsesTheActualContributionOfEachOverlappingDab() {
        assertTrue(Core.newDocument(10, 1, 0))
        val key = Core.configureRasterSurface(
            1, 1, tip, 1f, 0, 0, null, 1f, 1f, 0f, 0,
            textureMode = 3, textureMinimum = 0f, textureBackground = 0xff000000.toInt(),
        )
        assertTrue(key > 0)
        assertTrue(tap(1f, 1f, 0f, surface = key))
        assertEquals(0x40bfbfbf, Core.pick(4, 0))
        assertTrue(Core.moveStroke(floatArrayOf(5.5f, .5f, .5f), 1))
        // 64 units of white darkened by 25%, followed by 96 darkened by 50%.
        assertEquals(0xa0999999.toInt(), Core.pick(4, 0))
    }

    @Test fun veryLowPressureCanReduceALargeNonUniformStampBelowItsNativeSize() {
        assertTrue(Core.newDocument(9, 1, 0))
        fun start(pressure: Float) = Core.beginStampStroke(
            4.5f, .5f, pressure, -1, 32f, 2, 1, byteArrayOf(0, -1), .1f, 0f, false, copies,
            sizeMinimum = 0f, opacityMinimum = 1f, flowMinimum = 1f,
        )
        assertTrue(start(Float.MIN_VALUE))
        assertTrue(Core.endStroke())
        assertFalse(Core.info().canUndo)
        // The 2 x 1 source now covers 1 x .5 px. Its right half is opaque.
        assertTrue(start(1f / 32))
        assertEquals(64, alpha(4))
    }

    @Test fun invalidOrMixedPressureSettingsFailBeforeChangingEitherSurface() {
        assertTrue(Core.newDocument(10, 1, 0))
        val before = Core.info()
        val out = ByteArray(40)
        fun reject(size: Float, opacity: Float, flow: Float) {
            assertFalse(tap(size, opacity, flow))
            assertEquals(-1, Core.processScratchpad(
                Core.SCRATCH_BEGIN, 10, 1, floatArrayOf(4.5f, .5f, .25f), 1, Core.SCRATCH_STAMP,
                -1, 8f, 1f, 0f, .125f, 0, 1f, 1f, out, stampWidth = 1, stampHeight = 1, stampMask = tip,
                sizeMinimum = size, opacityMinimum = opacity, flowMinimum = flow,
            ))
        }
        for (bad in listOf(-1f, -.1f, 1.01f, Float.POSITIVE_INFINITY, Float.NaN)) {
            reject(bad, 0f, 0f)
            reject(0f, bad, 0f)
            reject(0f, 0f, bad)
        }
        assertEquals(before, Core.info())
        assertTrue(out.all { it == 0.toByte() })
        assertTrue(tap(0f, 0f, 0f))
        assertEquals(16, alpha(4))
    }
}
