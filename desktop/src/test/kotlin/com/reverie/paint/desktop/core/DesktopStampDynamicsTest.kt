// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampVariationPacket
import com.reverie.paint.studio.StampVariation
import kotlin.test.*

class DesktopStampDynamicsTest {
    @AfterTest fun close() = Core.closeDocument()

    private fun start(
        variation: StampVariation, x: Float, y: Float, size: Float, pressure: Float = 1f,
        w: Int = 1, h: Int = 1, tip: ByteArray = ByteArray(w * h) { -1 },
        spacing: Float = 2f, angle: Float = 0f, scatter: Float = 0f, bothAxes: Boolean = true,
        copies: FloatArray = floatArrayOf(), sizeMinimum: Float = 1f, ink: Int = -1,
    ) = assertTrue(Core.beginStampStroke(
        x, y, pressure, ink, size, w, h, tip, spacing, angle, false, copies,
        scatter = scatter, scatterBothAxes = bothAxes,
        sizeMinimum = sizeMinimum, opacityMinimum = 1f, flowMinimum = 1f,
        variation = variation.stampVariationPacket(),
    ))

    private fun move(vararg points: Float) = assertTrue(Core.moveStroke(points, points.size / 3))

    private fun pixels(w: Int, h: Int) = IntArray(w * h).also { assertTrue(Core.render(it)) }

    private fun alpha(x: Int, y: Int) = Core.pick(x, y) ushr 24

    @Test fun pressureContractsOnlyLocalHeightAndFiltersMixedScalesBeforeRotation() {
        val tip = byteArrayOf(-1, 0, 0, 0)
        val dynamics = StampVariation(roundnessMinimum = 0f)
        for (rotate in listOf(false, true)) {
            assertTrue(Core.newDocument(6, 6, 0))
            start(dynamics, if (rotate) 2.5f else 3f, if (rotate) 3f else 2.5f, 4f,
                .25f, 2, 2, tip, angle = if (rotate) 90f else 0f)
            val alpha = pixels(6, 6).map { it ushr 24 }
            // 2x along local X, half-size along Y. Average the two rows, interpolate within each.
            assertEquals(listOf(0, 128, 96, 32, 0, 0), List(6) { alpha[if (rotate) it * 6 + 2 else 12 + it] })
            assertEquals(256, alpha.sum())
            assertTrue(Core.endStroke())
            assertEquals(alpha, pixels(6, 6).map { it ushr 24 })
        }
        assertTrue(Core.newDocument(6, 6, 0))
        start(dynamics, 3f, 3f, 4f, Float.MIN_VALUE, 2, 2, tip)
        assertTrue(Core.endStroke())
        assertFalse(Core.info().canUndo)
    }

    @Test fun directionUsesTheLastEmittingSegmentAndPreservesTheTipAngleAndOrientation() {
        val dynamics = StampVariation(followDirection = true)
        assertTrue(Core.newDocument(36, 36, 0))
        start(dynamics, 6f, 6f, 6f, w = 6, h = 2, angle = 90f)
        move(17f, 6f, 1f)
        assertEquals(0, alpha(18, 6))
        move(18f, 6f, 1f, 18f, 18f, 0f)
        assertEquals(0, alpha(18, 18))
        move(18f, 18f, 1f)
        move(18f, 18f, 1f)
        val expected = IntArray(36 * 36)
        for (i in -3..2) for (j in -1..0) {
            expected[(6 + i) * 36 + 6 + j] = -1
            expected[(6 + i) * 36 + 18 + j] = -1
            expected[(18 + j) * 36 + 18 + i] = -1
        }
        assertContentEquals(expected, pixels(36, 36))
        Core.cancelStroke()
        // A new stroke has no tangent yet. It must not inherit the last vertical segment.
        start(dynamics, 6f, 6f, 6f, w = 6, h = 2)
        assertEquals(255, alpha(8, 5))
        assertEquals(0, alpha(5, 8))
    }

    @Test fun aLongTipCanTurnAndReachBackIntoViewWithItsCenterOutsideThePage() {
        assertTrue(Core.newDocument(48, 48, 0))
        val tip = ByteArray(64) { if (it % 32 < 2) -1 else 0 }
        start(StampVariation(followDirection = true), 24f, 46f, 32f, 0f, 32, 2, tip, spacing = .0625f)
        move(24f, 48f, 0f, 24f, 60f, 1f)
        // The left edge of each 32×2 tip turns upward and lands 16 px behind the pointer.
        val expected = IntArray(48 * 48) { if (it % 48 in 23..24 && it / 48 in 34..45) -1 else 0 }
        assertContentEquals(expected, pixels(48, 48))
    }

    @Test fun eachFlipAxisRandomizesIndependentlyInTheLocalFrame() {
        val mirror = floatArrayOf(1f, 0f, 0f, 0f, -1f, 8f)
        val tip = byteArrayOf(-1, 0, 0, 0)
        fun orientations(x: Boolean, y: Boolean): Set<Pair<Int, Int>> {
            assertTrue(Core.newDocument(256, 8, 0))
            start(StampVariation(flipXJitter = x, flipYJitter = y), 2f, 2f, 2f,
                w = 2, h = 2, tip = tip, angle = 90f, copies = mirror)
            move(254f, 2f, 1f)
            val pixels = pixels(256, 8)
            assertEquals(128, pixels.count { it != 0 })
            return (0 until 256 * 4).filter { pixels[it] != 0 }.mapTo(mutableSetOf()) {
                val col = it % 256
                val row = it / 256
                assertEquals(pixels[it], pixels[(7 - row) * 256 + col])
                col % 4 to row
            }
        }
        assertEquals(setOf(2 to 1, 2 to 2), orientations(true, false))
        assertEquals(setOf(1 to 1, 2 to 1), orientations(false, true))
        assertEquals(setOf(1 to 1, 1 to 2, 2 to 1, 2 to 2), orientations(true, true))
    }

    @Test fun distinctJitterChannelsAffectFootprintOrTransferAtFixedPressure() {
        fun marks(dynamics: StampVariation): List<List<Int>> {
            assertTrue(Core.newDocument(768, 12, 0))
            start(dynamics, 6f, 6f, 6f)
            move(762f, 6f, 1f)
            val image = pixels(768, 12)
            return List(64) { dab -> List(144) { image[(it / 12) * 768 + dab * 12 + it % 12] ushr 24 } }
        }
        val roundness = marks(StampVariation(roundnessJitter = .95f))
        assertTrue(roundness.map { it.sum() }.distinct().size > 8)
        assertTrue(roundness.all { mark ->
            mark.indices.filter { mark[it] > 0 }.map { it % 12 }.toSet() == (3..8).toSet()
        })
        val size = marks(StampVariation(sizeJitter = .9f))
        assertTrue(size.any { it[6 * 12 + 4] == 0 } && size.any { it[6 * 12 + 4] == 255 })
        assertTrue(size.all { mark -> mark.indices.all { mark[it] == mark[it % 12 * 12 + it / 12] } })
        val angle = marks(StampVariation(angleJitter = .25f))
        assertTrue(angle.distinct().size > 8)
        assertTrue(angle.any { mark -> mark.indices.any { it % 12 !in 3..8 && mark[it] in 1..254 } })
        for (dynamics in listOf(StampVariation(opacityJitter = .75f), StampVariation(flowJitter = .75f))) {
            val marks = marks(dynamics)
            assertTrue(marks.all { it.count { a -> a > 0 } == 36 })
            val levels = marks.map { mark -> mark.filter { it > 0 }.distinct().single() }
            assertTrue(levels.distinct().size > 8)
            assertTrue(levels.all { it in 64..255 })
        }
    }

    @Test fun countBuildsFlowAtEachStepAndPressureControlsNormalScatter() {
        assertTrue(Core.newDocument(48, 48, 0))
        assertTrue(Core.setBrushFlow(.25f))
        start(StampVariation(scatterCount = 3), 8f, 8f, 4f)
        move(16f, 8f, 1f)
        // Three successive applications of 25% flow reach 64, 112 and then 148.
        assertEquals(148, alpha(8, 8))
        assertEquals(148, alpha(16, 8))
        assertEquals(0, alpha(12, 8))
        Core.cancelStroke()
        assertTrue(Core.setBrushFlow(1f))
        val tip = ByteArray(16 * 16) { if (it / 16 in 7..8 && it % 16 in 7..8) -1 else 0 }
        fun exposed(pressure: Float): Set<Int> {
            start(StampVariation(scatterCount = 16, scatterPressure = true), 24f, 24f, 16f, pressure,
                16, 16, tip, scatter = 1f, bothAxes = false)
            val image = pixels(48, 48)
            Core.cancelStroke()
            val hits = image.indices.filter { image[it] != 0 }
            assertTrue(hits.all { it % 48 in 23..24 })
            return hits.mapTo(mutableSetOf()) { it / 48 }
        }
        assertTrue(exposed(.0625f).all { it in 22..25 })
        assertTrue(exposed(1f).size > 8)
    }

    @Test fun mirroredDynamicMarksReplayAcrossPacketBoundariesAndKeepSelectionCoverage() {
        val w = 224
        val h = 128
        val mirror = floatArrayOf(1f, 0f, 0f, 0f, -1f, h.toFloat())
        val dynamics = StampVariation(
            roundnessMinimum = .25f, sizeJitter = .6f, angleJitter = .25f, roundnessJitter = .8f,
            opacityJitter = .45f, flowJitter = .6f, scatterCount = 3, scatterPressure = true,
            followDirection = true, flipXJitter = true, flipYJitter = true,
        )
        val path = floatArrayOf(
            45f, 16f, .1f, 82f, 37f, .7f, -35f, 28f, .6f, 96f, 36f, .9f, 212f, 26f, 1f,
        )
        assertTrue(Core.newDocument(w, h, 0))
        assertTrue(Core.setSelection(28, 0, 172, h))
        fun paint(split: Boolean): IntArray {
            start(dynamics, 12f, 13f, 12f, w = 3, h = 2, tip = byteArrayOf(-1, 0, 42, -128, -1, 60),
                spacing = .5f, angle = 15f, scatter = .75f, bothAxes = false, copies = mirror)
            if (split) {
                for (i in path.indices step 3) move(path[i], path[i + 1], path[i + 2])
            } else move(*path)
            return pixels(w, h)
        }
        val original = paint(split = false)
        assertTrue(original.any { it != 0 })
        for (y in 0 until h / 2) for (x in 0 until w) {
            val ink = original[y * w + x]
            if (x !in 28..199) assertEquals(0, ink)
            assertEquals(ink, original[(h - 1 - y) * w + x], "pixel ($x,$y)")
        }
        assertTrue(Core.stashFreehand())
        assertContentEquals(original, paint(split = true))
        assertTrue(Core.endStroke())
        assertContentEquals(original, pixels(w, h))
        assertTrue(Core.undo())
        assertFalse(original.contentEquals(paint(split = true)))
    }

    @Test fun scratchpadKeepsDynamicsAfterBeginAndMatchesCommittedCanvas() {
        val w = 12
        val h = 24
        val tip = ByteArray(8) { -1 }
        val dynamics = StampVariation(roundnessMinimum = 0f, followDirection = true, scatterCount = 2)
        val out = ByteArray(w * h * 4)
        val path = floatArrayOf(6f, 18f, .5f)
        assertTrue(Core.newDocument(w, h, 0))
        assertEquals(2, Core.processScratchpad(
            Core.SCRATCH_BEGIN, w, h, floatArrayOf(6f, 6f, 0f), 1, Core.SCRATCH_STAMP, -1,
            8f, .5f, 0f, 1.5f, 0, 1f, 1f, out, stampWidth = 4, stampHeight = 2, stampMask = tip,
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = dynamics.stampVariationPacket(),
        ))
        assertTrue(out.all { it == 0.toByte() })
        assertEquals(1, Core.processScratchpad(
            Core.SCRATCH_END, w, h, path, 1, 0, 0, 0f, 0f, 0f, 0f, 0, 0f, 0f, out,
        ))
        val preview = List(w * h) { out[it * 4 + 3].toInt() and 255 }
        assertEquals(List(w * h) { if (it % w in 5..6 && it / w in 14..21) 192 else 0 }, preview)
        assertFalse(Core.info().canUndo)
        assertTrue(Core.setBrushFlow(.5f))
        start(dynamics, 6f, 6f, 8f, 0f, 4, 2, tip, spacing = 1.5f)
        move(*path)
        assertTrue(Core.endStroke())
        assertEquals(preview, pixels(w, h).map { it ushr 24 })
    }

    @Test fun normalLargeBrushSweepAndLongOffCanvasSegmentsStayWithinBudget() {
        val dynamics = StampVariation(scatterCount = 16, scatterPressure = true)
        assertTrue(Core.newDocument(8192, 512, 0))
        // Exercise the 512 px work estimate. Low pressure keeps the test's raster work small.
        start(dynamics, 1f, 256f, 512f, .025f, spacing = .05f, scatter = .25f, sizeMinimum = 0f)
        move(4097f, 256f, .025f, 8191f, 256f, .025f)
        assertTrue(alpha(4097, 256) > 0)
        Core.cancelStroke()

        assertTrue(Core.newDocument(32, 8, 0))
        start(dynamics, .5f, 4.5f, .5f, spacing = .05f)
        move(-1048576f, 4.5f, 1f, 1048576f, 4.5f, 1f)
        assertTrue((0..31).all { alpha(it, 4) > 0 })
        assertFalse(Core.moveStroke(floatArrayOf(1048577f, 4.5f, 1f), 1))
        assertTrue(Core.endStroke())
    }

    @Test fun excessiveBatchDoesNotAdvanceTheLiveStrokeOrMutateItsPreview() {
        assertTrue(Core.newDocument(2048, 512, 0))
        val dynamics = StampVariation(scatterCount = 16)
        start(dynamics, 1f, 256f, 512f, .025f, spacing = .05f, scatter = .05f, sizeMinimum = 0f)
        val excessive = FloatArray(18 * 3) {
            when (it % 3) {
                0 -> if (it % 6 == 0) 2047f else 1f
                1 -> 256f
                else -> .025f
            }
        }
        assertFalse(Core.moveStroke(excessive, excessive.size / 3))
        assertEquals(0, alpha(27, 256))
        move(27f, 256f, .025f)
        assertEquals(255, alpha(27, 256))
        // Dividing the excessive request in two must not reset the per-stroke allowance.
        assertTrue(Core.moveStroke(excessive, 9))
        val preview = pixels(2048, 512)
        assertFalse(Core.moveStroke(excessive.copyOfRange(27, 54), 9))
        assertContentEquals(preview, pixels(2048, 512))
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        assertEquals(0, alpha(1, 256))
    }

    @Test fun invalidPacketsAreRejectedOnBothSurfacesBeforeTheyStartAStroke() {
        assertTrue(Core.newDocument(8, 8, 0))
        val before = Core.info()
        val out = ByteArray(8 * 8 * 4)
        val tip = byteArrayOf(-1)
        val packet = assertNotNull(StampVariation(scatterCount = 2).stampVariationPacket())
        fun reject(values: FloatArray, minimum: Float = 1f) {
            assertFalse(Core.beginStampStroke(
                4f, 4f, 1f, -1, 2f, 1, 1, tip, 1f, 0f, false, floatArrayOf(),
                sizeMinimum = minimum, opacityMinimum = minimum, flowMinimum = minimum, variation = values,
            ))
            assertEquals(-1, Core.processScratchpad(
                Core.SCRATCH_BEGIN, 8, 8, floatArrayOf(4f, 4f, 1f), 1, Core.SCRATCH_STAMP,
                -1, 2f, 1f, 0f, 1f, 0, 1f, 1f, out, stampWidth = 1, stampHeight = 1, stampMask = tip,
                sizeMinimum = minimum, opacityMinimum = minimum, flowMinimum = minimum, variation = values,
            ))
        }
        reject(packet, minimum = -1f)
        reject(packet.copyOf(10))
        reject(packet.copyOf(12))
        for (i in packet.indices) {
            val invalid = when (i) {
                in 0..5 -> listOf(-.1f, 1.1f, Float.NaN)
                6 -> listOf(0f, 1.5f, 17f, Float.POSITIVE_INFINITY)
                else -> listOf(.5f, -1f, Float.NaN)
            }
            for (bad in invalid) reject(packet.copyOf().also { it[i] = bad })
        }
        assertEquals(before, Core.info())
        assertTrue(out.all { it == 0.toByte() })
        start(StampVariation(scatterCount = 16), 4f, 4f, 2f, ink = 0)
        move(6f, 4f, 1f)
        assertTrue(Core.endStroke())
        assertFalse(Core.info().canUndo)
    }
}
