// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.BrushStart
import com.reverie.paint.desktop.DesktopShapeReplay
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.Point2D
import com.reverie.paint.model.QuickShapeResult
import com.reverie.paint.model.QuickShapeType
import com.reverie.paint.studio.QuickShapeOptions
import com.reverie.paint.studio.StudioQuickShape
import com.reverie.paint.studio.StampAxisChannel as Axis
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampMotionCurve
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.withMotionCurve
import com.reverie.paint.studio.withPressureCurve
import com.reverie.paint.studio.withTiltCurve
import kotlin.test.*

class DesktopStampMotionTest {
    private val width = 240
    private val height = 64
    private val mask = ByteArray(8) { -1 }
    private val flat = StampPreset(16f, 1f, 1f, 1f, 1f, 1f)
    private val mirror = floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f)

    private fun StampPreset.drive(
        sensor: BrushSensor, span: Int = 1, repeat: Boolean = false, channel: Axis = Axis.Opacity,
        points: List<CurvePoint> = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f)),
    ) = withMotionCurve(
        StampMotionCurve(channel, DynamicOptionConfig(channel.name, true, sensor.id, points), span, repeat),
    )

    private fun press(
        preset: StampPreset, copies: FloatArray = floatArrayOf(), packet: FloatArray? = preset.stampPacket(),
    ) = Core.beginStampStroke(
        16f, 32f, .5f, -1, preset.diameter, 4, 2, mask, 1.5f, 0f, false, copies,
        sizeMinimum = preset.sizeMinimum, opacityMinimum = preset.opacityMinimum, flowMinimum = preset.flowMinimum,
        variation = packet, tiltX = 30f,
    )

    private fun at(x: Int, y: Int = 32) = Core.pick(x, y) ushr 24
    private fun pixels() = IntArray(width * height).also { assertTrue(Core.render(it)) }
    private fun row(n: Int) = List(n) { at(16 + it * 24) }
    private fun move(x: Float, ms: Int) {
        assertTrue(Core.moveStroke(floatArrayOf(x, 32f, .5f), 1, intArrayOf(ms), floatArrayOf(30f, 0f)))
    }

    @BeforeTest fun open() {
        assertTrue(Core.newDocument(width, height, 0))
        assertTrue(Core.setBrushFlow(1f))
    }

    @AfterTest fun close() = Core.closeDocument()

    @Test fun quickShapeUsesTheAndroidReplayRateAcrossBatchesAndRestartsForEachPreview() {
        // 144 px at 1500 px/s is 96 ms. A very dense capture crosses two native batch boundaries.
        for (knots in listOf(2, 577)) {
            val path = FloatArray(knots * 6)
            for (i in 0 until knots) {
                path[i * 6] = 16f + 144f * i / (knots - 1)
                path[i * 6 + 1] = 32f
                path[i * 6 + 2] = .5f
                path[i * 6 + 3] = 30f
            }
            val end = Point2D(160f, 32f)
            val line = QuickShapeResult(QuickShapeType.LINE, listOf(Point2D(16f, 32f), end))
            val replay = DesktopShapeReplay(path, line, pressure = true, timed = true)
            val tip = flat.drive(BrushSensor.TIME, 192)
            val brush = BrushStart { _, _, _, _ -> press(tip) }
            assertTrue(press(tip))
            move(160f, 192)
            assertEquals(255, at(160))
            repeat(2) {
                StudioQuickShape().begin(line, end, QuickShapeOptions(), replay::request) {}
                assertTrue(replay.update(brush, final = true))
                assertEquals(listOf(0, 21, 43, 64, 85, 106, 128), row(7))
            }
            assertTrue(replay.finish(brush, keepOriginal = false))
            val image = pixels()
            assertTrue(Core.undo())
            assertEquals(0, at(160))
            assertTrue(Core.redo())
            assertContentEquals(image, pixels())
            assertTrue(Core.undo())
        }
    }

    @Test fun speedIsSmoothedBeforeSpacingAndNormalizedToThirtyPixelsPerMs() {
        val preset = flat.drive(BrushSensor.SPEED)
        assertTrue(press(preset))
        move(88f, 4)
        // 72 px in 4 ms = 0.6. Three dabs interpolate from the stationary start.
        assertEquals(listOf(0, 51, 102, 153), row(4))
        move(112f, 8)
        assertEquals(102, at(112))
        move(136f, 509)
        assertEquals(0, at(136))
        move(160f, 513)
        assertEquals(51, at(160))
        assertTrue(Core.endStroke())
        val image = pixels()
        assertTrue(Core.undo())
        assertEquals(0, at(88))
        assertTrue(Core.redo())
        assertContentEquals(image, pixels())
        assertTrue(Core.undo())
        assertTrue(press(preset))
        move(40f, 16)
        assertEquals(13, at(40))
        Core.cancelStroke()
    }

    @Test fun fadeCountsDabsAcrossBatchBoundariesIncludingClippedAndZeroPressurePositions() {
        val preset = flat.drive(BrushSensor.FADE, 8)
        assertTrue(press(preset))
        move(40f, 2)
        move(88f, 4)
        assertEquals(listOf(0, 32, 64, 96), row(4))
        Core.cancelStroke()
        assertTrue(press(preset))
        // Move three steps left, two outside the canvas. Return without painting until the last step.
        val path = floatArrayOf(-56f, 32f, 0f, -8f, 32f, 0f, 16f, 32f, .5f)
        assertTrue(Core.moveStroke(path, 3))
        assertEquals(191, at(16))
        Core.cancelStroke()
        val repeat = flat.drive(BrushSensor.FADE, 3, repeat = true)
        assertTrue(press(repeat, mirror))
        move(112f, 12)
        assertEquals(listOf(0, 85, 170, 0, 85), row(5))
        for (x in 0 until width / 2) assertEquals(at(x), at(width - 1 - x))
        Core.cancelStroke()
    }

    @Test fun progressWrapsAfterInterpolationAndCombinesWithPressureAndInclination() {
        val tip = flat.drive(BrushSensor.TIME, 80, repeat = true)
            .drive(BrushSensor.DISTANCE, 96)
            .withPressureCurve(StampChannel.Opacity, DynamicOptionConfig("Opacity", true))
            .withTiltCurve(Axis.Opacity, DynamicOptionConfig("Opacity", true, BrushSensor.TILT_X.id))
        assertTrue(press(tip))
        move(136f, 100)
        // t=20,40,60,80,100 ms. Both input axes contribute a factor of one half each.
        assertEquals(listOf(0, 4, 16, 36, 0, 16), row(6))
        assertTrue(Core.endStroke())
        val image = pixels()
        assertTrue(Core.undo())
        assertTrue(press(tip))
        for (i in 1..5) move(16f + i * 24, 20 * i)
        assertTrue(Core.endStroke())
        assertContentEquals(image, pixels())
    }

    @Test fun fractionalFlowDoesNotCollapseRepeatedImpressionsOrMultiplyFadeIndex() {
        val tip = flat.copy(variation = StampVariation(scatterCount = 2))
            .drive(BrushSensor.FADE, 4, channel = Axis.Flow)
        assertTrue(press(tip))
        move(112f, 32)
        assertEquals(0, at(16))
        assertTrue(at(40) in 110..113)
        assertTrue(at(64) in 190..193)
        assertTrue(at(88) in 238..240)
        assertEquals(255, at(112))
    }

    @Test fun perStrokeRandomFollowsReflectionsAndOnlyAdvancesOnTheNextPress() {
        val tip = flat.drive(BrushSensor.FUZZY_STROKE)
        val values = mutableSetOf<Int>()
        repeat(5) {
            assertTrue(press(tip, mirror))
            move(64f, 12)
            move(112f, 24)
            values += at(16)
            assertEquals(List(5) { at(16) }, row(5))
            for (x in 0 until width / 2) assertEquals(at(x), at(width - 1 - x))
            Core.cancelStroke()
        }
        assertTrue(values.size > 1)
    }

    @Test fun timeChangesTheShapeAndRotationInCanvasAndScratchpad() {
        val tip = flat.drive(BrushSensor.TIME, 40, channel = Axis.Rotation)
            .drive(BrushSensor.TIME, 20, channel = Axis.Size)
            .drive(BrushSensor.DISTANCE, 48, channel = Axis.Ratio)
        assertTrue(press(tip))
        move(112f, 40)
        assertTrue(Core.endStroke())
        assertEquals(0, at(16))
        assertEquals(255, at(40, 29))
        assertEquals(0, at(43))
        assertEquals(255, at(70))
        assertEquals(0, at(64, 26))
        val image = pixels()
        assertTrue(Core.undo())
        val out = ByteArray(width * height * 4)
        val input = floatArrayOf(16f, 32f, .5f, 112f, 32f, .5f)
        assertEquals(2, Core.processScratchpad(
            Core.SCRATCH_BEGIN, width, height, input, 2, Core.SCRATCH_STAMP, -1,
            tip.diameter, 1f, 0f, 1.5f, 0, 1f, 1f, out, elapsedMs = intArrayOf(0, 40),
            stampWidth = 4, stampHeight = 2, stampMask = mask, sizeMinimum = 1f, opacityMinimum = 1f,
            flowMinimum = 1f, variation = tip.stampPacket(),
        ))
        assertEquals(1, Core.processScratchpad(
            Core.SCRATCH_END, width, height, floatArrayOf(), 0, 0, 0, 0f, 0f, 0f, 0f, 0, 0f, 0f, out,
        ))
        assertEquals(image.map { it ushr 24 }, List(image.size) { out[it * 4 + 3].toInt() and 255 })
        assertFalse(Core.info().canUndo)
    }

    @Test fun invalidMotionPacketsAndBackwardTimeDoNotChangeTheDocumentOrPartialStroke() {
        val tip = flat.drive(BrushSensor.TIME, 24)
        val packet = assertNotNull(tip.stampPacket())
        assertEquals(16384f, packet[18])
        assertEquals(1049, packet.size)
        val invalid = buildList {
            add(packet.copyOf(packet.size - 1))
            add(packet.copyOf(packet.size + 1))
            add(packet.copyOf(19))
            add(packet + packet.copyOfRange(19, packet.size))
            for (i in 19..24) add(packet.copyOf().apply { this[i] = Float.NaN })
            for (i in 19..22) add(packet.copyOf().apply { this[i] = .5f })
            for (i in 19..20) add(packet.copyOf().apply { this[i] = 5f })
            add(packet.copyOf().apply { this[21] = 0f })
            add(packet.copyOf().apply { this[21] = Float.MAX_VALUE })
            add(packet.copyOf().apply { this[20] = 0f })
            add(packet.copyOf().apply { this[23] = .5f })
            add(packet.copyOf().apply { this[lastIndex] = 2f })
        }
        invalid.forEach { assertFalse(press(tip, packet = it)) }
        assertFalse(Core.info().canUndo)
        assertTrue(press(tip))
        move(40f, 12)
        val before = pixels()
        val path = floatArrayOf(64f, 32f, .5f, 88f, 32f, .5f)
        assertFalse(Core.moveStroke(path, 2, intArrayOf(30, 20)))
        assertContentEquals(before, pixels())
        // A different batch with an older timestamp must not rewind elapsed time.
        move(64f, 4)
        assertEquals(listOf(0, 128, 128), row(3))
    }
}
