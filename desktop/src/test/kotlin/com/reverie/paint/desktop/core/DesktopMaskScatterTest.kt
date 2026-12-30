// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import kotlin.math.abs
import kotlin.test.*

class DesktopMaskScatterTest {
    @AfterTest fun close() = Core.closeDocument()

    // The centroid of this 2x2 dot measures displacement of either tip independently.
    private val dot = ByteArray(64) { if (it % 8 in 3..4 && it / 8 in 3..4) -1 else 0 }
    private fun configure(scatter: Float, both: Boolean, mask: ByteArray = dot, ratio: Float = .25f) =
        Core.configureRasterSurface(
            0, 0, null, 1f, 8, 8, mask, ratio, 1.5f, 0f, 0,
            scatter = scatter, scatterBothAxes = both,
        )

    private fun pixels(width: Int, height: Int) = IntArray(width * height).also { assertTrue(Core.render(it)) }

    @Test fun scatterUsesStrokeNormalsAndMirrorsOneSampleAcrossBranches() = verifyScatter(primary = false)

    @Test fun customStampScattersAlongNormalsAndSharesSamplesAcrossSymmetryBranches() = verifyScatter(primary = true)

    private fun verifyScatter(primary: Boolean) {
        val width = 12 * 64
        val height = 48
        assertTrue(Core.newDocument(width, height, 0))
        val mirror = floatArrayOf(1f, 0f, 0f, 0f, -1f, height.toFloat())
        fun paint(amount: Float, both: Boolean): List<Pair<Float, Float>> {
            if (primary) {
                assertTrue(Core.beginStampStroke(
                    6f, 12f, 1f, -1, 8f, 8, 8, dot, 1.5f, 0f, false, mirror,
                    scatter = amount, scatterBothAxes = both,
                ))
            } else {
                val key = configure(amount, both)
                assertTrue(key > 0)
                assertTrue(Core.beginSymmetricStroke(6f, 12f, 1f, -1, 32f, Core.ROUND, mirror, key))
            }
            for (end in listOf(51f, 342f, width - 6f)) {
                assertTrue(Core.moveStroke(floatArrayOf(end, 12f, 1f), 1))
            }
            val image = pixels(width, height)
            for (y in 0 until height / 2) {
                val other = height - 1 - y
                assertContentEquals(
                    image.copyOfRange(y * width, (y + 1) * width),
                    image.copyOfRange(other * width, (other + 1) * width),
                )
            }
            assertTrue(Core.endStroke())
            assertContentEquals(image, pixels(width, height))
            assertTrue(Core.undo())
            assertTrue(pixels(width, height).all { it == 0 })
            return List(64) { i ->
                var sum = 0
                var dx = 0f
                var dy = 0f
                for (y in 6..17) for (x in 0..11) {
                    val alpha = image[y * width + i * 12 + x] ushr 24
                    sum += alpha
                    dx += (x - 5.5f) * alpha
                    dy += (y - 11.5f) * alpha
                }
                assertTrue(sum in 1016..1024, "Dab $i coverage $sum")
                dx / sum to dy / sum
            }
        }
        val baseline = List(64) { 0f to 0f }
        assertEquals(baseline, paint(0f, true))
        val normal = paint(.5f, false)
        assertTrue(normal.all { (x, y) -> x == 0f && abs(y) <= 4.01f })
        assertTrue(normal.any { it.second < -1f } && normal.any { it.second > 1f })
        val plane = paint(.5f, true)
        assertTrue(plane.all { (x, y) -> abs(x) <= 4.01f && abs(y) <= 4.01f })
        assertTrue(plane.any { (x, y) -> abs(x) > 1f && abs(y) > 1f })
        assertNotEquals(plane, paint(.5f, true))
        assertEquals(baseline, paint(0f, false))
    }

    @Test fun quickShapeReplaysUseTheSamePrimaryAndSecondaryScatterUntilPenUp() {
        for (primary in listOf(true, false)) {
            assertTrue(Core.newDocument(384, 64, 0))
            val surface = if (primary) 0L else configure(.5f, true)
            fun replay(): IntArray {
                val started = if (primary) Core.beginStampStroke(
                    12f, 32f, 1f, -1, 8f, 8, 8, dot, 1.5f, 0f, false, floatArrayOf(), scatter = .5f,
                ) else Core.beginStroke(12f, 32f, 1f, -1, 32f, Core.ROUND, surface = surface)
                assertTrue(started)
                assertTrue(Core.moveStroke(floatArrayOf(372f, 32f, 1f), 1))
                return pixels(384, 64)
            }
            val original = replay()
            assertTrue(Core.stashFreehand())
            assertContentEquals(original, replay())
            Core.cancelStroke()
            assertContentEquals(original, replay())
            assertTrue(Core.endStroke())
            assertContentEquals(original, pixels(384, 64))
            assertTrue(Core.undo())
            assertFalse(original.contentEquals(replay()))
            Core.cancelStroke()
        }
    }

    @Test fun scratchpadUsesPrimaryScatterAndRejectsInvalidSettingsWithoutTouchingTheDocument() {
        val w = 384
        val h = 24
        val image = ByteArray(w * h * 4)
        assertTrue(Core.newDocument(w, h, 0))
        val before = Core.info()
        for (bad in listOf(-.1f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertFalse(Core.beginStampStroke(
                6f, 12f, 1f, -1, 8f, 8, 8, dot, 1.5f, 0f, false, floatArrayOf(), scatter = bad,
            ))
        }
        fun start(scatter: Float) = Core.processScratchpad(
            Core.SCRATCH_BEGIN, w, h, floatArrayOf(6f, 12f, 1f), 1,
            Core.SCRATCH_STAMP, -1, 8f, 1f, 0f, 1.5f, 0, 1f, 1f, image,
            stampWidth = 8, stampHeight = 8, stampMask = dot, scatter = scatter, scatterBothAxes = false,
        )
        assertEquals(-1, start(Float.NaN))
        assertEquals(2, start(.5f))
        assertEquals(1, Core.processScratchpad(
            Core.SCRATCH_END, w, h, floatArrayOf(w - 6f, 12f, 1f), 1,
            0, 0, 0f, 0f, 0f, 0f, 0, 0f, 0f, image,
        ))
        val ink = (0 until w * h).filter { image[it * 4 + 3].toInt() != 0 }
        assertTrue(ink.any { it / w !in 11..12 })
        assertTrue(ink.all { it % 12 in 5..6 })
        assertEquals(before, Core.info())
        assertTrue(pixels(w, h).all { it == 0 })
    }

    @Test fun turnThenStationaryPressureUsesLastNormalAndKeepsTheDabAtTheSameStep() {
        assertTrue(Core.newDocument(144, 144, 0))
        val key = configure(.5f, false)
        assertTrue(Core.beginStroke(12f, 12f, 1f, -1, 32f, Core.ROUND, surface = key))
        assertTrue(Core.moveStroke(floatArrayOf(132f, 12f, 1f), 1))
        for (y in 24..132 step 12) {
            assertTrue(Core.moveStroke(floatArrayOf(132f, y.toFloat(), 0f, 132f, y.toFloat(), 1f), 2))
        }
        assertTrue(Core.endStroke())
        val image = pixels(144, 144)
        val columns = (24..132 step 12).map { y ->
            val ink = (126..137).filter { x -> image[y * 144 + x] != 0 }
            assertTrue(ink.isNotEmpty())
            for (x in 126..137) {
                assertEquals(image[y * 144 + x], image[(y - 1) * 144 + x])
                assertEquals(0, image[(y - 2) * 144 + x])
                assertEquals(0, image[(y + 1) * 144 + x])
            }
            ink
        }
        assertTrue(columns.distinct().size > 1)
    }

    @Test fun dabsWhoseUnscatteredBoundsAreOutsideTheCanvasCanStillReachIt() {
        assertTrue(Core.newDocument(1536, 16, 0))
        val solid = ByteArray(64) { -1 }
        fun paint(amount: Float) = run {
            val key = configure(amount, false, solid, .125f)
            assertTrue(Core.beginStroke(6f, 6f, 1f, -1, 64f, Core.ROUND, surface = key))
            assertTrue(Core.moveStroke(floatArrayOf(6f, -6f, 1f, 1530f, -6f, 1f), 2))
            assertTrue(Core.endStroke())
            pixels(1536, 16).also { assertTrue(Core.undo()) }
        }
        assertTrue(paint(0f).slice(24..1535).all { it == 0 })
        assertTrue(paint(1f).slice(24..1535).any { it != 0 })
    }

    @Test fun nativeValidationRejectsNonFiniteAndOutOfRangeStrengthWithoutInvalidatingPreviousKey() {
        assertTrue(Core.newDocument(24, 24, 0))
        val key = configure(.5f, true)
        for (bad in listOf(-.01f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0L, configure(bad, false))
        }
        assertTrue(Core.beginStroke(12f, 12f, 1f, -1, 32f, Core.ROUND, surface = key))
        assertTrue(Core.endStroke())
    }
}
