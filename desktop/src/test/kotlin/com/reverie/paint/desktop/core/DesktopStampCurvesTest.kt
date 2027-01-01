// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampVariation
import com.reverie.paint.studio.withPressureCurve
import kotlin.test.*

class DesktopStampCurvesTest {
    private val flat = StampPreset(48f, 1f, 1f, 1f, 1f, 1f)

    private fun StampPreset.valley(channel: StampChannel, value: Float) = withPressureCurve(
        channel, DynamicOptionConfig(
            channel.name, enabled = true,
            points = listOf(CurvePoint(0f, 1f), CurvePoint(.5f, value), CurvePoint(1f, 1f)),
        ),
    )

    private fun press(
        tip: StampPreset, pressure: Float = .5f, packet: FloatArray? = tip.stampPacket(), scatter: Float = 0f,
    ) = Core.beginStampStroke(
        48f, 48f, pressure, -1, tip.diameter, 1, 1, byteArrayOf(-1), .25f, 0f, false, floatArrayOf(),
        scatter = scatter, sizeMinimum = tip.sizeMinimum, opacityMinimum = tip.opacityMinimum,
        flowMinimum = tip.flowMinimum, variation = packet,
    )

    private fun alpha(x: Int, y: Int) = Core.pick(x, y) ushr 24
    @BeforeTest fun open() = assertTrue(Core.newDocument(96, 96, 0))
    @AfterTest fun close() = Core.closeDocument()

    @Test fun descendingPressureControlsAreIndependentAndSurviveHistory() {
        val tip = flat.valley(StampChannel.Ratio, .5f)
            .valley(StampChannel.Flow, .25f)
            .valley(StampChannel.Size, .5f)
            .valley(StampChannel.Opacity, .5f)
            .valley(StampChannel.Scatter, 0f)
        assertTrue(press(tip, scatter = 1f))
        assertTrue(Core.endStroke())
        // A centred 24 by 12 rectangle, 50% opacity and 25% flow. Scatter is zero at this knot.
        assertEquals(32, alpha(48, 48))
        assertEquals(32, alpha(37, 43))
        assertEquals(0, alpha(35, 48))
        assertEquals(0, alpha(48, 41))
        assertTrue(Core.undo())
        assertEquals(0, alpha(48, 48))
        assertTrue(Core.redo())
        assertEquals(32, alpha(48, 48))
        assertTrue(Core.undo())
        assertTrue(press(tip, pressure = 1f))
        assertTrue(Core.endStroke())
        assertEquals(255, alpha(25, 25))
    }

    @Test fun lowFlowCanBuildUpEvenWhenBothEndpointsAreFullFlow() {
        val tip = flat.copy(variation = StampVariation(scatterCount = 2)).valley(StampChannel.Flow, .25f)
        assertTrue(press(tip))
        assertTrue(Core.endStroke())
        assertEquals(112, alpha(48, 48))
        assertTrue(Core.undo())
        assertTrue(press(flat))
        assertTrue(Core.endStroke())
        assertEquals(255, alpha(48, 48))
    }

    @Test fun pressureBetweenKnotsTracksTheNaturalSplineAndDisabledCurvesStayOutOfThePacket() {
        val tip = flat.valley(StampChannel.Opacity, 0f)
        assertTrue(press(tip, pressure = .25f))
        // Independent natural-spline reference at x=.25 is .3125.
        assertEquals(80, alpha(48, 48))
        Core.cancelStroke()
        val channel = StampChannel.Opacity
        val disabled = tip.withPressureCurve(channel, tip.curves.getValue(channel).copy(enabled = false))
        assertNull(disabled.stampPacket())
        assertTrue(press(disabled))
        assertEquals(255, alpha(48, 48))
    }

    @Test fun malformedTablesDoNotStartAStrokeOrChangeHistory() {
        val tip = flat.valley(StampChannel.Flow, .2f)
        val packet = assertNotNull(tip.stampPacket())
        val invalid = buildList {
            add(packet.copyOf(19))
            add(packet.copyOf(packet.size - 1))
            add(packet.copyOf(packet.size + 1))
            for (mask in listOf(0f, 1.5f, 3f, 16f, 32f, Float.NaN, Float.POSITIVE_INFINITY)) {
                add(packet.copyOf().apply { this[18] = mask })
            }
            for (value in listOf(-.1f, 1.1f, Float.NaN, Float.NEGATIVE_INFINITY)) {
                add(packet.copyOf().apply { this[lastIndex] = value })
            }
        }
        for (data in invalid) {
            assertFalse(press(tip, packet = data))
            assertEquals(0, alpha(48, 48))
            assertFalse(Core.info().canUndo)
        }
        assertTrue(press(tip))
        assertEquals(51, alpha(48, 48))
    }
}
