// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.*
import kotlin.test.*

class DesktopStampHatchingTest {
    private val ink = 0xff255f91.toInt()
    private val paper = 0xffe8c756.toInt()
    private val grid = StampHatching(0f, 8f, 2f, 0f, 0f, subpixel = true)
    private val preset = StampPreset(25f, 1f, 1f, 1f, 1f, 1f, hatching = grid)
    private val width = 104
    private val height = 40

    @BeforeTest fun open() {
        assertTrue(Core.newDocument(width, height, 0))
        assertTrue(Core.setBrushFlow(1f))
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun start(
        hatch: StampHatching = grid, tip: StampPreset = preset.copy(hatching = hatch),
        pressure: Float = 1f, mirror: Boolean = false,
        packet: FloatArray? = tip.stampPacket(paper),
    ) = Core.beginStampStroke(
        16.5f, 16.5f, pressure, ink, tip.diameter, 3, 3, ByteArray(9) { -1 }, .25f, 0f, false,
        if (mirror) floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f) else floatArrayOf(),
        sizeMinimum = tip.sizeMinimum, opacityMinimum = tip.opacityMinimum, flowMinimum = 1f, variation = packet,
    )

    private fun pixels() = IntArray(width * height) { Core.pick(it % width, it / width) }

    @Test fun continuousGridUsesDocumentOriginAndUncheckedThicknessKeepsThinStripes() {
        assertTrue(start(grid.copy(originY = 1f, thickness = 6f)))
        assertTrue(Core.moveStroke(floatArrayOf(76.5f, 17.5f, 1f), 1))
        for (x in 9..78) for (y in 8..23) {
            val stripe = y in 8..10 || y in 16..18
            assertEquals(if (stripe) ink else 0, Core.pick(x, y), "pixel $x,$y")
        }
        val painted = pixels()
        assertTrue(Core.endStroke())
        assertContentEquals(painted, pixels())
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.redo())
        assertContentEquals(painted, pixels())
    }

    @Test fun evenAndOddStripesHaveTheSameCoverageWithOrWithoutAntialiasing() {
        for (smooth in listOf(true, false)) for (vertical in listOf(true, false)) for (size in 1..7) {
            val hatch = grid.copy(
                angle = if (vertical) 90f else 0f, thickness = size * 2f, antialias = smooth,
                originX = -2f, originY = 3f,
            )
            assertTrue(start(hatch))
            val alpha = (12..19).sumOf { i ->
                (if (vertical) Core.pick(i, 16) else Core.pick(16, i)) ushr 24
            }
            assertTrue(kotlin.math.abs(alpha - size * 255) <= 1, "width=$size alpha=$alpha vertical=$vertical")
            Core.cancelStroke()
        }
    }

    @Test fun crossingThresholdLineWidthAndPitchUseIndependentPressureCurvesWithBothMaskWords() {
        val axes = mapOf(StampAxisChannel.Size to DynamicOptionConfig("Size", true, BrushSensor.TILT_X.id))
        var tip = preset.copy(
            hatching = grid.copy(style = HatchStyle.Perpendicular, thickness = 5f),
            tilt = axes,
        )
        for (channel in listOf(StampChannel.Crosshatching, StampChannel.Separation, StampChannel.Thickness)) {
            tip = tip.withPressureCurve(channel, DynamicOptionConfig(channel.name, true))
        }
        // The upper word must not discard the lowest bit of a simultaneous size curve.
        tip = tip.withPressureCurve(
            StampChannel.Size,
            DynamicOptionConfig("Size", true, points = listOf(CurvePoint(0f, 1f), CurvePoint(1f, 1f))),
        )
        val wire = assertNotNull(tip.stampPacket())
        assertTrue(tip.valid)
        assertEquals((1 shl 20) + (1 shl 9) + 1, wire[18].toInt())
        assertEquals(1 + 4 + 8 + 16, wire[19].toInt())
        assertTrue(start(tip = tip, pressure = .2f))
        assertEquals(ink, Core.pick(18, 16))
        assertEquals(0, Core.pick(16, 18))
        assertEquals(0, Core.pick(18, 17))
        assertEquals(0, Core.pick(18, 20))
        Core.cancelStroke()
        assertTrue(start(tip = tip, pressure = .6f))
        assertEquals(ink, Core.pick(16, 18))
        assertEquals(ink, Core.pick(18, 17))
        assertEquals(ink, Core.pick(18, 20))
        assertEquals(0, Core.pick(18, 18))
    }

    @Test fun foregroundSecondaryColorAndMirroringStayAlignedEvenWithAnOffsetOrigin() {
        val upright = grid.copy(angle = 90f, originX = 3f, background = true)
        assertTrue(start(upright, mirror = true))
        for (x in 6..26) {
            val expected = if (x % 8 == 3) ink else paper
            assertEquals(expected, Core.pick(x, 16))
            assertEquals(expected, Core.pick(width - 1 - x, 16))
        }
        assertEquals(0, Core.pick(31, 16))
        Core.cancelStroke()
        assertTrue(pixels().all { it == 0 })
        assertTrue(start(upright.copy(background = false, originX = 3.25f, antialias = true)))
        assertTrue(Core.pick(19, 16) ushr 24 in 190..192)
        assertTrue(Core.pick(20, 16) ushr 24 in 63..65)
        assertEquals(0, Core.pick(18, 16))
    }

    @Test fun moireCrossAngleAndRandomnessAreStableAcrossInputBatchesAndSymmetry() {
        val hatch = grid.copy(style = HatchStyle.Moire, crossScale = 1f, randomCross = true)
        fun draw(split: Boolean): IntArray {
            assertTrue(start(hatch, mirror = true))
            val points = floatArrayOf(24.5f, 16.5f, .5f, 31.5f, 16.5f, .7f)
            if (split) {
                assertTrue(Core.moveStroke(points.copyOfRange(0, 3), 1))
                assertTrue(Core.moveStroke(points.copyOfRange(3, 6), 1))
            } else assertTrue(Core.moveStroke(points, 2))
            assertTrue(Core.endStroke())
            return pixels()
        }
        val first = draw(false)
        assertTrue(first.any { it == ink })
        for (y in 0 until height) for (x in 0 until width / 2) {
            assertEquals(first[y * width + x], first[y * width + width - 1 - x])
        }
        close()
        open()
        assertContentEquals(first, draw(true))
    }

    @Test fun invalidExtendedMasksAndContradictoryFlagsFailBeforeTheFirstPixel() {
        val wire = assertNotNull(preset.stampPacket())
        assertEquals(35, wire.size)
        for ((i, bad) in listOf(
            18 to 1048575f, 18 to 1114112f, 18 to 2097152f, 19 to 0f, 19 to .5f, 19 to 2f,
            19 to 32f, 20 to 91f, 21 to 0f, 22 to Float.NaN, 23 to 301f, 24 to -301f,
            25 to 5f, 25 to .5f, 26 to 8f, 26 to 1f, 27 to .1f, 28 to 2f, 29 to -1f,
            30 to 1f, 31 to -.1f, 32 to 2f, 33 to Float.NaN, 34 to -2f,
        )) assertFalse(start(packet = wire.copyOf().also { it[i] = bad }), "index=$i value=$bad")
        assertFalse(start(packet = wire.copyOf(34)))
        assertFalse(start(packet = wire.copyOf(36)))
        assertTrue(pixels().all { it == 0 })
        assertTrue(start())
    }
}
