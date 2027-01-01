// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.StrokeTilts
import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.model.BrushSensor
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.model.PenTilt
import com.reverie.paint.studio.StampAxisChannel
import com.reverie.paint.studio.StampColor
import com.reverie.paint.studio.StampMotionCurve
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.StampTangent
import com.reverie.paint.studio.StampTangent.Source
import com.reverie.paint.studio.withMotionCurve
import kotlin.test.*

class DesktopStampTangentTest {
    private val width = 48
    private val height = 16
    private val tip = StampPreset(1f, 1f, 1f, 1f, 1f, 1f, tangent = StampTangent())
    private val mask = byteArrayOf(-1)
    private val red = 0xffff0000.toInt()

    @BeforeTest fun open() {
        assertTrue(Core.newDocument(width, height, 0))
        assertTrue(Core.setBrushFlow(1f))
    }

    @AfterTest fun close() = Core.closeDocument()

    private fun start(
        x: Float = 0f, y: Float = 0f, settings: StampTangent = StampTangent(),
        packet: FloatArray? = tip.copy(tangent = settings).stampPacket(),
        color: Int = red, mirror: Boolean = false, erase: Boolean = false, rotation: Float = 0f,
    ) = Core.beginStampStroke(
        2.5f, 2.5f, 1f, color, 1f, 1, 1, mask, 2f, 0f, erase,
        if (mirror) floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f) else floatArrayOf(),
        sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = packet, tiltX = x, tiltY = y,
        rotation = rotation,
    )

    private fun move(x: Int, y: Int, tx: Float = 0f, ty: Float = 0f) {
        assertTrue(Core.moveStroke(floatArrayOf(x + .5f, y + .5f, 1f), 1, tilts = floatArrayOf(tx, ty)))
    }

    private fun checkRgb(expected: Long, x: Int = 2, y: Int = 2) {
        assertEquals(expected.toInt().toUInt().toString(16), Core.pick(x, y).toUInt().toString(16))
    }

    @Test fun tiltProjectionInterpolatesBeforeEncodingAndSurvivesUndoRedo() {
        assertTrue(start())
        checkRgb(0xff8080ff)
        move(6, 2, 60f)
        checkRgb(0xffbf80dd, 4)
        checkRgb(0xffff8000, 6)
        move(10, 2, ty = 60f)
        checkRgb(0xff800000, 10)
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        checkRgb(0, 6)
        assertTrue(Core.redo())
        checkRgb(0xffbf80dd, 4)
        checkRgb(0xff800000, 10)
        assertTrue(start(packet = tip.copy(tangent = null).stampPacket()))
        checkRgb(0xffff0000)
        Core.cancelStroke()
        assertTrue(start(packet = tip.stampPacket(erase = true), erase = true))
        checkRgb(0)
        Core.cancelStroke()
        checkRgb(0xff8080ff)
    }

    @Test fun tangentFollowsEachMirroredPathAndResetsAtPenDown() {
        val settings = StampTangent(Source.Drawing)
        assertTrue(start(settings = settings, mirror = true))
        move(10, 2)
        checkRgb(0xff008000, 10)
        checkRgb(0xffff8000, 37)
        move(10, 10)
        checkRgb(0xff80ff00, 10, 10)
        checkRgb(0xff80ff00, 37, 10)
        Core.cancelStroke()
        assertTrue(start(settings = settings))
        checkRgb(0xff008000)
        Core.cancelStroke()
    }

    @Test fun channelOrderPolarityHeightAndOpacityAreIndependent() {
        assertTrue(start(y = 60f, settings = StampTangent(green = 3)))
        checkRgb(0xff80ff00)
        Core.cancelStroke()
        assertTrue(start(x = 60f, settings = StampTangent(red = 5, green = 1, blue = 3), color = 0x80443322.toInt()))
        checkRgb(0x80ff0080)
        Core.cancelStroke()
        assertTrue(start(x = -60f, settings = StampTangent(sensitivity = 0f)))
        checkRgb(0xff8080ff)
        Core.cancelStroke()
        assertTrue(start(x = 60f, settings = StampTangent(Source.Mix)))
        checkRgb(0xff800000)
        Core.cancelStroke()
        assertTrue(start(x = -60f, settings = StampTangent(Source.Rotation)))
        checkRgb(0xff80ff00)
        Core.cancelStroke()
    }

    @Test fun barrelAxisFollowsTheShortArcAndRejectsInvalidSamplesBeforePainting() {
        val brush = StampTangent(Source.Rotation)
        assertFalse(start(x = 60f, settings = brush, rotation = Float.NaN))
        assertTrue(start(x = 60f, settings = brush, rotation = 90f))
        checkRgb(0xffff8000)
        Core.cancelStroke()
        assertTrue(start(y = 60f, settings = brush, rotation = 170f))
        val axes = StrokeTilts()
        axes[0] = PenTilt.of(0f, 60f, -170f)
        val path = floatArrayOf(6.5f, 2.5f, 1f)
        val bad = assertNotNull(axes.input).copyOf()
        bad[2 * Core.MAX_BATCH] = 181f
        assertFalse(Core.moveStroke(path, 1, tilts = bad))
        checkRgb(0, 4)
        assertTrue(Core.moveStroke(path, 1, tilts = axes.input))
        checkRgb(0xff800000, 4)
        assertTrue(Core.endStroke())
        assertTrue(Core.undo())
        checkRgb(0, 4)
        assertTrue(Core.redo())
        checkRgb(0xff800000, 4)
    }

    @Test fun scratchpadStartsAndMovesWithTheMatchingBarrelAxesInOneBatch() {
        val preset = tip.copy(tangent = StampTangent(Source.Rotation))
        val axes = StrokeTilts()
        axes[0] = PenTilt.of(60f, 0f, -90f)
        axes[1] = PenTilt.of(60f, 0f, 0f)
        val out = ByteArray(width * height * 4)
        val path = floatArrayOf(2.5f, 2.5f, 1f, 6.5f, 2.5f, 1f)
        assertEquals(2, Core.processScratchpad(
            Core.SCRATCH_BEGIN, width, height, path, 2, Core.SCRATCH_STAMP, red,
            1f, 1f, 0f, 2f, 0, 1f, 1f, out, stampWidth = 1, stampHeight = 1, stampMask = mask,
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f,
            variation = preset.stampPacket(), tilts = axes.input,
        ))
        assertEquals(1, Core.processScratchpad(
            Core.SCRATCH_END, width, height, path, 0, 0, 0, 0f, 0f, 0f, 0f, 0, 0f, 0f, out,
        ))
        fun pixel(x: Int) = List(4) { out[(2 * width + x) * 4 + it].toInt() and 255 }
        assertEquals(listOf(0, 128, 0, 255), pixel(2))
        assertEquals(listOf(0, 255, 128, 255), pixel(6))
        assertFalse(Core.info().canUndo)
    }

    @Test fun scratchpadReusesTiltAndTimeTablesWithoutPaintingTheDocument() {
        val option = DynamicOptionConfig(
            "Opacity", true, BrushSensor.TIME.id, listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f)),
        )
        val preset = tip.withMotionCurve(StampMotionCurve(StampAxisChannel.Opacity, option, 40))
        val out = ByteArray(width * height * 4)
        assertEquals(2, Core.processScratchpad(
            Core.SCRATCH_BEGIN, width, height, floatArrayOf(2.5f, 2.5f, 1f), 1, Core.SCRATCH_STAMP, red,
            1f, 1f, 0f, 2f, 0, 1f, 1f, out, stampWidth = 1, stampHeight = 1, stampMask = mask,
            sizeMinimum = 1f, opacityMinimum = 1f, flowMinimum = 1f, variation = preset.stampPacket(),
        ))
        assertEquals(1, Core.processScratchpad(
            Core.SCRATCH_END, width, height, floatArrayOf(6.5f, 2.5f, 1f), 1, 0, 0, 0f, 0f, 0f, 0f, 0, 0f, 0f, out,
            elapsedMs = intArrayOf(40), tilts = floatArrayOf(-60f, 0f),
        ))
        fun pixel(x: Int) = List(4) { out[(2 * width + x) * 4 + it].toInt() and 255 }
        assertEquals(listOf(0, 0, 0, 0), pixel(2))
        assertEquals(listOf(111, 64, 32, 128), pixel(4))
        assertEquals(listOf(0, 128, 0, 255), pixel(6))
        assertFalse(Core.info().canUndo)
        checkRgb(0, 6)
    }

    @Test fun malformedSettingsCannotStartOrContaminateAnotherStroke() {
        assertFalse(tip.copy(smudge = StampSmudge()).valid)
        assertFalse(tip.copy(variation = tip.variation.copy(color = StampColor(.2f))).valid)
        assertFalse(tip.copy(tangent = StampTangent(blue = -1)).valid)
        assertFalse(tip.copy(tangent = StampTangent(sensitivity = Float.NaN)).valid)
        val packet = assertNotNull(tip.stampPacket())
        assertEquals(25, packet.size)
        assertEquals(1 shl 15, packet[18].toInt())
        for (i in 19 until packet.size) {
            for (value in listOf(Float.NaN, Float.NEGATIVE_INFINITY, -1f, if (i == 19) 4f else 6f)) {
                assertFalse(start(packet = packet.copyOf().apply { this[i] = value }))
            }
        }
        for (i in 19..22) assertFalse(start(packet = packet.copyOf().apply { this[i] = .5f }))
        assertFalse(start(packet = packet.copyOf(24)))
        assertFalse(start(packet = packet.copyOf(26)))
        assertFalse(start(packet = packet.copyOf().apply { this[18] += 256f }))
        assertFalse(start(packet = packet.copyOf().apply { this[11] = .5f }))
        assertFalse(Core.info().canUndo)
        assertTrue(start())
        checkRgb(0xff8080ff)
        Core.cancelStroke()
    }
}
