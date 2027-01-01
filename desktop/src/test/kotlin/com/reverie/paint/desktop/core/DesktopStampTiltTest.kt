// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampAxisChannel as Tilt
import com.reverie.paint.studio.withPressureCurve
import com.reverie.paint.studio.withTiltCurve
import kotlin.test.*

class DesktopStampTiltTest {
    private val width = 96
    private val height = 64
    private val mask = ByteArray(8) { -1 }
    private val flat = StampPreset(16f, 1f, 1f, 1f, 1f, 1f)

    private fun StampPreset.use(channel: Tilt, sensor: BrushSensor = channel.tiltSensors.first()) =
        withTiltCurve(channel, DynamicOptionConfig(channel.name, true, sensor.id))

    private fun press(
        tip: StampPreset, x: Float, y: Float, packet: FloatArray? = tip.stampPacket(),
        copies: FloatArray = floatArrayOf(), rotation: Float = 0f,
    ) = Core.beginStampStroke(
        16f, 32f, .5f, -1, tip.diameter, 4, 2, mask, 1.5f, 0f, false, copies,
        sizeMinimum = tip.sizeMinimum, opacityMinimum = tip.opacityMinimum, flowMinimum = tip.flowMinimum,
        variation = packet, tiltX = x, tiltY = y, rotation = rotation,
    )

    private fun alpha(x: Int, y: Int) = Core.pick(x, y) ushr 24
    private fun pixels() = IntArray(width * height).also { assertTrue(Core.render(it)) }

    @BeforeTest fun open() {
        assertTrue(Core.newDocument(width, height, 0))
        assertTrue(Core.setBrushFlow(1f))
    }

    @AfterTest fun close() = Core.closeDocument()

    @Test fun pressureAndTiltMultiplyWithoutLosingTheMouseFallback() {
        val tip = flat.use(Tilt.Opacity).withPressureCurve(StampChannel.Opacity, DynamicOptionConfig("Opacity", true))
        assertTrue(press(tip, 30f, 0f))
        assertTrue(Core.endStroke())
        // acos(30/60) is 60 degrees, so 2/3 elevation * 1/2 pressure.
        assertEquals(85, alpha(16, 32))
        assertTrue(Core.undo())
        assertEquals(0, alpha(16, 32))
        assertTrue(Core.redo())
        assertEquals(85, alpha(16, 32))
        assertTrue(Core.undo())
        assertTrue(press(tip, 0f, 0f))
        assertTrue(Core.endStroke())
        assertEquals(128, alpha(16, 32))
    }

    @Test fun orthogonalAxesAffectDifferentDimensionsAndTransfer() {
        val tip = flat.use(Tilt.Size, BrushSensor.TILT_X).use(Tilt.Ratio, BrushSensor.TILT_Y)
            .use(Tilt.Flow, BrushSensor.TILT_X).use(Tilt.Opacity, BrushSensor.TILT_Y)
        assertTrue(press(tip, -30f, 30f))
        assertTrue(Core.endStroke())
        for (y in 28..36) for (x in 8..24) {
            assertEquals(if (x in 12..19 && y in 31..32) 64 else 0, alpha(x, y), "($x, $y)")
        }
        assertTrue(Core.undo())
        assertTrue(press(tip, 0f, -30f))
        assertEquals(128, alpha(8, 30))
        assertEquals(0, alpha(16, 29))
    }

    @Test fun barrelRotationTurnsAnUprightBrushAndIgnoresTheInclinationDirection() {
        val opacity = flat.use(Tilt.Opacity, BrushSensor.ROTATION)
        assertTrue(press(opacity, 0f, 0f, rotation = 90f))
        assertEquals(191, alpha(16, 32))
        Core.cancelStroke()
        assertTrue(press(opacity, 0f, -20f, rotation = -90f))
        assertEquals(64, alpha(16, 32))
        Core.cancelStroke()
        val tip = flat.use(Tilt.Rotation, BrushSensor.ROTATION).use(Tilt.Size)
        assertTrue(press(tip, 0f, 0f, rotation = 90f))
        assertEquals(255, alpha(16, 24))
        assertEquals(0, alpha(20, 32))
        Core.cancelStroke()
        val angular = flat.use(Tilt.Rotation, BrushSensor.ROTATION)
        assertTrue(press(angular, -30f, 0f))
        assertEquals(0, alpha(16, 24))
        assertEquals(255, alpha(20, 32))
        Core.cancelStroke()
        assertTrue(press(angular, 0f, 30f, rotation = -90f))
        assertEquals(255, alpha(16, 24))
        assertEquals(0, alpha(20, 32))
        Core.cancelStroke()
        val bad = assertNotNull(angular.stampPacket()).apply { this[19] = 5f }
        assertFalse(press(angular, 0f, 0f, packet = bad))
    }

    @Test fun directionRotatesBeforeReflectionAndDoesNotAffectUprightInput() {
        val tip = flat.use(Tilt.Rotation)
        val mirror = floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f)
        assertTrue(press(tip, 30f, 0f, copies = mirror))
        assertTrue(Core.endStroke())
        assertEquals(255, alpha(16, 24))
        assertEquals(255, alpha(80, 39))
        assertEquals(0, alpha(20, 32))
        assertEquals(0, alpha(75, 32))
        assertTrue(Core.undo())
        assertTrue(press(tip, 0f, 0f))
        assertEquals(0, alpha(16, 24))
        assertEquals(255, alpha(20, 32))
        Core.cancelStroke()
        assertTrue(press(tip, 30f, 30f, copies = mirror))
        assertTrue(Core.endStroke())
        val image = pixels()
        for (row in 0 until height) for (column in 0 until width / 2) {
            val pixel = row * width + column
            assertEquals(image[pixel], image[row * width + width - 1 - column])
        }
    }

    @Test fun tiltIsInterpolatedBetweenSamplesAndTheScratchpadUsesTheIdenticalResponse() {
        val tip = flat.use(Tilt.Opacity, BrushSensor.TILT_X)
        val path = floatArrayOf(64f, 32f, .5f)
        val end = floatArrayOf(-45f, 0f)
        assertTrue(press(tip, -15f, 0f))
        assertTrue(Core.moveStroke(path, 1, tilts = end))
        assertTrue(Core.endStroke())
        val image = pixels()
        assertEquals(191, alpha(16, 32))
        assertEquals(128, alpha(40, 32))
        assertEquals(64, alpha(64, 32))
        assertTrue(Core.undo())
        assertTrue(press(tip, -15f, 0f))
        assertTrue(Core.moveStroke(floatArrayOf(40f, 32f, .5f), 1, tilts = floatArrayOf(-30f, 0f)))
        assertTrue(Core.moveStroke(path, 1, tilts = end))
        assertTrue(Core.endStroke())
        assertContentEquals(image, pixels())
        assertTrue(Core.undo())
        val out = ByteArray(width * height * 4)
        assertEquals(2, Core.processScratchpad(
            Core.SCRATCH_BEGIN, width, height, floatArrayOf(16f, 32f, .5f), 1, Core.SCRATCH_STAMP, -1,
            tip.diameter, 1f, 0f, 1.5f, 0, 1f, 1f, out, stampWidth = 4, stampHeight = 2, stampMask = mask,
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = tip.stampPacket(),
            tilts = floatArrayOf(-15f, 0f),
        ))
        assertEquals(1, Core.processScratchpad(
            Core.SCRATCH_END, width, height, path, 1, 0, 0, 0f, 0f, 0f, 0f, 0, 0f, 0f, out, tilts = end,
        ))
        assertEquals(image.map { it ushr 24 }, List(image.size) { out[it * 4 + 3].toInt() and 255 })
        assertFalse(Core.info().canUndo)
    }

    @Test fun malformedAxesAndInvalidSamplesFailBeforeTheFirstPixelInTheBatch() {
        val tip = flat.use(Tilt.Size)
        val packet = assertNotNull(tip.stampPacket())
        assertEquals(512f, packet[18])
        val invalid = buildList {
            add(packet.copyOf(packet.size - 1))
            add(packet.copyOf(packet.size + 1))
            for (code in listOf(Float.NaN, -1f, 1.5f, 3f, 5f)) add(packet.copyOf().apply { this[19] = code })
            for (strength in listOf(Float.NaN, .2f, 2f)) add(packet.copyOf().apply { this[20] = strength })
            add(packet.copyOf().apply { this[18] = Tilt.Rotation.tiltBit.toFloat() })
            add(packet.copyOf().apply { this[lastIndex] = Float.NaN })
        }
        invalid.forEach { assertFalse(press(tip, 10f, 10f, it)) }
        assertFalse(press(tip, 61f, 0f))
        assertFalse(press(tip, 0f, Float.NaN))
        assertFalse(Core.info().canUndo)
        assertEquals(0, alpha(16, 32))
        assertTrue(press(tip, 10f, 0f))
        val initial = pixels()
        val path = floatArrayOf(40f, 32f, .5f, 64f, 32f, .5f)
        for (axes in listOf(floatArrayOf(0f), floatArrayOf(10f, 0f, 0f, -61f), floatArrayOf(0f, 0f, Float.NaN, 0f))) {
            assertFalse(Core.moveStroke(path, 2, tilts = axes))
            assertContentEquals(initial, pixels())
        }
        assertTrue(Core.moveStroke(path, 2, tilts = floatArrayOf(20f, 0f, 30f, 0f)))
        assertTrue(Core.endStroke())
        assertEquals(255, alpha(64, 32))
    }
}
