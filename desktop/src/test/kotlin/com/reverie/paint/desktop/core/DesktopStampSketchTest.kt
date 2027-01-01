// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampSketch
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.StampTangent
import com.reverie.paint.studio.withPressureCurve
import kotlin.test.*

class DesktopStampSketchTest {
    private val width = 64
    private val height = 36
    private val ink = 0xff3f77ff.toInt()
    private val settings = StampSketch(simpleMode = true, offset = 0f, probability = 1f, distanceDensity = false)
    private val preset = StampPreset(48f, 1f, 1f, 1f, 1f, 1f, sketch = settings)

    @BeforeTest fun open() {
        assertTrue(Core.newDocument(width, height, 0))
        assertTrue(Core.setBrushFlow(1f))
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun start(
        tip: StampPreset = preset,
        mirror: Boolean = false,
        mask: ByteArray = ByteArray(9) { -1 },
        packet: FloatArray? = tip.stampPacket(),
        erase: Boolean = false,
        pressure: Float = 1f,
    ) = Core.beginStampStroke(
        4.5f, 4.5f, pressure, ink, tip.diameter, 3, 3, mask, 2f, 0f, erase,
        if (mirror) floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f) else floatArrayOf(),
        sizeMinimum = tip.sizeMinimum, opacityMinimum = tip.opacityMinimum, flowMinimum = 1f, variation = packet,
    )

    private fun move(x: Int, y: Int, pressure: Float = 1f) =
        assertTrue(Core.moveStroke(floatArrayOf(x + .5f, y + .5f, pressure), 1))

    private fun pixels() = IntArray(width * height) { Core.pick(it % width, it / width) }

    @Test fun hardLinesUseTheRequestedPixelWidthOnEitherSideOfAHalfPixelBoundary() {
        for (vertical in listOf(false, true)) for (start in listOf(10f, 10.5f, 10.25f, 10.75f)) {
            for (size in 1..12) {
                val tip = preset.copy(sketch = settings.copy(lineWidth = size, probability = 0f))
                assertTrue(Core.beginStampStroke(
                    start, start, 1f, ink, tip.diameter, 3, 3, ByteArray(9) { -1 }, 1f, 0f, false, floatArrayOf(),
                    sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = tip.stampPacket(),
                ))
                val end = if (vertical) floatArrayOf(start, 31f, 1f) else floatArrayOf(31f, start, 1f)
                assertTrue(Core.moveStroke(end, 1))
                val painted = (0..20).count { if (vertical) Core.pick(it, 21) == ink else Core.pick(21, it) == ink }
                assertEquals(size, painted, "start=$start vertical=$vertical")
                Core.cancelStroke()
            }
        }
    }

    @Test fun segmentsUseRecentPointerSamplesRatherThanRepeatedDabsAndCommitOnce() {
        assertTrue(start(mirror = true))
        assertEquals(ink, Core.pick(4, 4))
        assertEquals(0, Core.pick(5, 4))
        move(20, 4)
        assertEquals(ink, Core.pick(12, 4))
        assertEquals(0, Core.pick(12, 12))
        move(20, 20)
        assertEquals(ink, Core.pick(12, 12))
        assertEquals(ink, Core.pick(width - 13, 12))
        assertEquals(0, Core.pick(12, 15))
        val expected = pixels()
        assertTrue(Core.endStroke())
        assertContentEquals(expected, pixels())
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.redo())
        assertContentEquals(expected, pixels())
        assertTrue(start(erase = true))
        move(20, 4)
        move(20, 20)
        assertEquals(0, Core.pick(12, 12))
        Core.cancelStroke()
        assertContentEquals(expected, pixels())
    }

    @Test fun diameterMaskOpacityAndDensityGateTheChordWithoutBreakingTheBaseStroke() {
        fun draw(options: StampSketch, diameter: Float = 48f, mask: ByteArray = ByteArray(9) { -1 }): Boolean {
            assertTrue(start(preset.copy(sketch = options, diameter = diameter), mask = mask))
            move(20, 4)
            move(20, 20)
            assertEquals(ink, Core.pick(20, 10))
            val connected = Core.pick(12, 12) != 0
            Core.cancelStroke()
            assertEquals(0, Core.pick(12, 12))
            return connected
        }
        assertTrue(draw(settings))
        assertFalse(draw(settings, diameter = 42f))
        assertFalse(draw(settings.copy(distanceOpacity = true)))
        assertFalse(draw(settings.copy(distanceDensity = true, probability = .25f)))
        assertFalse(draw(settings.copy(probability = 0f)))
        assertFalse(draw(settings.copy(simpleMode = false), mask = ByteArray(9) { if (it == 0) 0 else -1 }))
        assertTrue(draw(settings.copy(simpleMode = false), mask = ByteArray(9) { if (it == 0) -1 else 0 }))
        assertTrue(start(preset.copy(sketch = settings.copy(makeConnection = false))))
        assertEquals(0, Core.pick(4, 4))
        move(20, 4)
        assertEquals(ink, Core.pick(12, 4))
    }

    @Test fun offsetAndMagnetDetermineWhichSideOfTheCurrentPointGetsInk() {
        assertTrue(start(preset.copy(sketch = settings.copy(makeConnection = false, offset = .25f))))
        move(20, 4)
        assertEquals(ink, Core.pick(12, 4))
        assertEquals(0, Core.pick(21, 4))
        Core.cancelStroke()
        val centered = settings.copy(makeConnection = false, offset = .25f, magnetify = false)
        assertTrue(start(preset.copy(sketch = centered)))
        move(20, 4)
        assertEquals(0, Core.pick(12, 4))
        assertEquals(ink, Core.pick(21, 4))
    }

    @Test fun randomizedColorOpacityAndSymmetryAreIndependentOfBatchBoundaries() {
        val sketch = settings.copy(randomRGB = true, randomOpacity = true, probability = .7f, antiAliasing = true)
        val samples = floatArrayOf(20.5f, 4.5f, 1f, 20.5f, 20.5f, 1f, 8.5f, 16.5f, .5f, 4.5f, 14.5f, 1f)
        fun draw(split: Boolean): IntArray {
            assertTrue(start(preset.copy(sketch = sketch), mirror = true))
            if (split) {
                for (i in samples.indices step 3) assertTrue(Core.moveStroke(samples.copyOfRange(i, i + 3), 1))
            } else assertTrue(Core.moveStroke(samples, samples.size / 3))
            assertTrue(Core.endStroke())
            return pixels()
        }
        val expected = draw(false)
        assertTrue(expected.any { it ushr 24 in 1..254 && (it and 0xffffff) != (ink and 0xffffff) })
        for (y in 0 until height) for (x in 0 until width / 2) {
            assertEquals(expected[y * width + x], expected[y * width + width - 1 - x])
        }
        close()
        open()
        assertContentEquals(expected, draw(true))
    }

    @Test fun pressureTablesAfterTiltControlWidthDensityAndOffsetIndependently() {
        val axis = DynamicOptionConfig("Opacity", true, BrushSensor.TILT_ELEVATION.id)
        var tip = preset.copy(sketch = settings.copy(lineWidth = 8), tilt = mapOf(StampAxisChannel.Opacity to axis))
        for (channel in listOf(StampChannel.LineWidth, StampChannel.Density, StampChannel.OffsetScale)) {
            val curve = DynamicOptionConfig(channel.name, true, points = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f)))
            tip = tip.withPressureCurve(channel, curve)
        }
        assertTrue(tip.valid)
        assertEquals(3, tip.curves.size)
        assertTrue(start(tip, pressure = .25f))
        move(24, 4, .25f)
        assertEquals(0, Core.pick(14, 7))
        move(24, 28, 1f)
        assertEquals(ink, Core.pick(27, 23))
    }

    @Test fun longContactExpiresOldNeighborsWithoutLosingTheNextConnectionOrUndo() {
        assertTrue(start(preset.copy(sketch = settings.copy(makeConnection = false))))
        // Fill the history away from the original point and outside the next point's radius.
        // A wrapped link to the original sample would add an unwanted horizontal stroke.
        val hold = FloatArray(Core.MAX_BATCH * 3)
        for (i in hold.indices step 3) {
            hold[i] = 52.5f
            hold[i + 1] = 4.5f
            hold[i + 2] = .7f
        }
        repeat(8192 / Core.MAX_BATCH + 1) { assertTrue(Core.moveStroke(hold, Core.MAX_BATCH)) }
        move(20, 4)
        assertTrue(pixels().all { it == 0 })
        move(20, 20)
        assertEquals(0, Core.pick(12, 4))
        assertEquals(ink, Core.pick(20, 12))
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.redo())
        assertEquals(ink, Core.pick(20, 12))
    }

    @Test fun zeroPressureSamplesDoNotConnectOrLeaveAnAnchorAfterAnInputGap() {
        assertTrue(start(preset.copy(sketch = settings.copy(makeConnection = false))))
        move(20, 4, 0f)
        move(20, 20)
        assertEquals(0, Core.pick(12, 4))
        assertEquals(0, Core.pick(20, 12))
        assertEquals(ink, Core.pick(12, 12))
    }

    @Test fun invalidPacketsAndRejectedBatchesDoNotLeavePartialConnections() {
        val wire = assertNotNull(preset.stampPacket())
        assertFalse(preset.copy(tangent = StampTangent()).valid)
        assertFalse(preset.copy(smudge = StampSmudge()).valid)
        assertEquals(33, wire.size)
        for ((index, value) in listOf(
            18 to 0f, 18 to 65537f, 18 to 98304f, 18 to 65792f, 18 to 131072f, 19 to .5f, 19 to 101f,
            20 to Float.NaN, 21 to 2.01f, 22 to 2f, 29 to .5f, 30 to -1f, 31 to Float.NaN, 32 to 1.01f,
        )) assertFalse(start(packet = wire.copyOf().also { it[index] = value }), "index=$index value=$value")
        assertFalse(start(packet = wire.copyOf(31)))
        assertFalse(start(packet = wire.copyOf(34)))
        assertTrue(start())
        assertFalse(Core.moveStroke(floatArrayOf(20.5f, 4.5f, 1f, 2f, Float.NaN, 1f), 2))
        move(20, 20)
        assertEquals(0, Core.pick(12, 4))
        assertEquals(ink, Core.pick(12, 12))
    }
}
