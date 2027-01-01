// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.*
import kotlin.test.*

class DesktopStampCurveBrushTest {
    private val ink = 0xff085994.toInt()
    private val width = 144
    private val height = 68
    private val curve = StampCurveBrush(history = 3, smoothing = true)
    private val tip = StampPreset(3f, 1f, 1f, 1f, 1f, 1f, curveBrush = curve)
    private val path = floatArrayOf(12.5f, 44.5f, 1f, 32.5f, 4.5f, 1f, 52.5f, 44.5f, 1f)

    @BeforeTest fun open() {
        assertTrue(Core.newDocument(width, height, 0))
        assertTrue(Core.setBrushFlow(1f))
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun start(
        preset: StampPreset = tip, mirror: Boolean = false, packet: FloatArray? = preset.stampPacket(),
        scatter: Float = 0f,
    ) = Core.beginStampStroke(
        5.5f, 44.5f, 1f, ink, preset.diameter, 1, 1, byteArrayOf(-1), .2f, 0f, false,
        if (mirror) floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f) else floatArrayOf(),
        scatter = scatter, sizeMinimum = preset.sizeMinimum, opacityMinimum = 1f, flowMinimum = 1f, variation = packet,
    )

    private fun pixels() = IntArray(width * height) { Core.pick(it % width, it / width) }

    @Test fun quadraticWaitsForHistoryThenMatchesItsMidpointAndUndoSnapshot() {
        assertTrue(start())
        assertTrue(Core.moveStroke(path, 2))
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.moveStroke(path.copyOfRange(6, 9), 1))
        assertEquals(ink, Core.pick(32, 24))
        assertEquals(0, Core.pick(32, 4))
        assertEquals(0, Core.pick(32, 44))
        val painted = pixels()
        assertTrue(Core.endStroke())
        assertContentEquals(painted, pixels())
        assertTrue(Core.undo())
        assertTrue(pixels().all { it == 0 })
        assertTrue(Core.redo())
        assertContentEquals(painted, pixels())
        assertTrue(Core.undo())
        assertTrue(start())
        assertTrue(Core.moveStroke(path, 2))
        assertTrue(pixels().all { it == 0 })
    }

    @Test fun cubicUsesBothInteriorControlsAndKeepsItsBaseConnectionIndependent() {
        val points = floatArrayOf(
            12.5f, 44.5f, 1f, 12.5f, 4.5f, 1f, 52.5f, 4.5f, 1f, 52.5f, 44.5f, 1f,
        )
        val solid = StampCurveBrush(4, makeConnection = true, curvesOpacity = .4f)
        assertTrue(start(tip.copy(curveBrush = solid)))
        assertTrue(Core.moveStroke(points, 4))
        assertEquals(ink, Core.pick(32, 4))
        assertEquals(102, Core.pick(32, 14) ushr 24)
        assertEquals(0, Core.pick(32, 44))
        Core.cancelStroke()
        assertTrue(start(tip.copy(curveBrush = solid.copy(curvesOpacity = 0f))))
        assertTrue(Core.moveStroke(points, 4))
        assertEquals(ink, Core.pick(32, 4))
        assertEquals(0, Core.pick(32, 14))
    }

    @Test fun pressureWidthAndCurveOpacityControlDifferentPartsOfTheStroke() {
        var brush = tip.copy(
            diameter = 10f,
            curveBrush = curve.copy(curvesOpacity = .8f, widthScale = .8f, opacityScale = .5f),
        )
        for (channel in listOf(StampChannel.LineWidth, StampChannel.CurvesOpacity)) {
            brush = brush.withPressureCurve(channel, DynamicOptionConfig(channel.name, true))
        }
        assertTrue(brush.valid)
        val packet = assertNotNull(brush.stampPacket())
        assertEquals((1 shl 20) + (1 shl 17), packet[18].toInt())
        assertEquals(32 + 64, packet[19].toInt())
        for (p in listOf(.5f, 1f)) {
            assertTrue(start(brush))
            assertTrue(Core.moveStroke(floatArrayOf(12f, 44f, p, 32f, 44f, p, 52f, 44f, p), 3))
            val alpha = Core.pick(32, 44) ushr 24
            assertEquals((102 * p).toInt(), alpha)
            assertEquals((8 * p).toInt(), (36..52).count { Core.pick(32, it) != 0 })
            Core.cancelStroke()
        }
    }

    @Test fun mirroredWindowWrapsAndSurvivesArbitraryBatchBoundaries() {
        val points = FloatArray(900 * 3)
        for (i in 0 until 900) {
            points[3 * i] = 8.5f + i % 57
            points[3 * i + 1] = 6.5f + (i / 57) * 3
            points[3 * i + 2] = .7f
        }
        fun draw(batch: Int): IntArray {
            assertTrue(start(tip.copy(curveBrush = curve.copy(history = 300)), mirror = true))
            for (i in 0 until 900 step batch) {
                val size = minOf(900 - i, batch)
                assertTrue(Core.moveStroke(points.copyOfRange(3 * i, 3 * (i + size)), size))
            }
            return pixels().also { Core.cancelStroke() }
        }
        val first = draw(73)
        assertTrue(first.any { it == ink })
        for (y in 0 until height) for (x in 0 until width / 2) {
            assertEquals(first[y * width + x], first[y * width + width - 1 - x])
        }
        assertContentEquals(first, draw(31))
        assertTrue(pixels().all { it == 0 })
    }

    @Test fun malformedOrMixedSettingsCannotStartOrLeaveAPartialStroke() {
        val wire = assertNotNull(tip.stampPacket())
        assertEquals(26, wire.size)
        for ((index, invalid) in listOf(
            6 to 2f, 7 to 1f, 19 to 16f, 19 to 33f, 19 to 64f, 19 to 128f, 20 to 1f,
            20 to 301f, 20 to 3.25f, 21 to 2f, 22 to -1f, 23 to Float.NaN, 24 to -.1f, 25 to 1.1f,
        )) assertFalse(start(packet = wire.copyOf().also { it[index] = invalid }), "index=$index value=$invalid")
        assertFalse(start(packet = wire.copyOf(25)))
        assertFalse(start(packet = wire.copyOf(27)))
        assertTrue(pixels().all { it == 0 })
        assertTrue(start(scatter = .95f))
        assertTrue(Core.moveStroke(path, 3))
        assertEquals(ink, Core.pick(32, 24))
    }
}
