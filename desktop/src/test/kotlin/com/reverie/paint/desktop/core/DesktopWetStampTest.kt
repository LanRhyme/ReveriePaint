// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.desktop.stampPacket
import com.reverie.paint.model.CurvePoint
import com.reverie.paint.model.DynamicOptionConfig
import com.reverie.paint.studio.StampChannel
import com.reverie.paint.studio.StampPreset
import com.reverie.paint.studio.StampSmudge
import com.reverie.paint.studio.forStroke
import com.reverie.paint.studio.withPressureCurve
import kotlin.test.*

class DesktopWetStampTest {
    private val width = 192
    private val height = 48
    private val red = 0xffff0000.toInt()
    private val blue = 0xff0000ff.toInt()
    private val green = 0xff00ff00.toInt()
    private val layer = LayerInfo(1, "Ink", true, 255)
    private val source = IntArray(width * height) { if (it % width < 37) red else blue }
    private val brush = StampPreset(9f, 1f, 1f, 1f, 1f, 1f, smudge = StampSmudge())
    private val dulling = StampSmudge(mode = StampSmudge.DULLING)
    private val clear = IntArray(source.size)
    private val point = 24 * width + 41

    private fun open(data: IntArray = source, overlay: IntArray? = null) {
        val layers = if (overlay == null) listOf(layer) else listOf(layer, layer.copy(id = 2))
        val planes = if (overlay == null) arrayOf(data) else arrayOf(data, overlay)
        assertTrue(Core.replaceDocument(width, height, layers, planes, layers.lastIndex))
    }

    private fun begin(
        settings: StampSmudge = StampSmudge(), preset: StampPreset = brush.copy(smudge = settings),
        packet: FloatArray? = preset.stampPacket(), x: Float = 32.5f, ink: Int = green,
        pressure: Float = 1f, step: Float = 1f, copies: FloatArray = floatArrayOf(),
    ) = Core.beginStampStroke(
        x, 24.5f, pressure, ink, preset.diameter, 1, 1, byteArrayOf(-1), step, 0f, false, copies,
        sizeMinimum = preset.sizeMinimum, opacityMinimum = preset.opacityMinimum,
        flowMinimum = preset.flowMinimum, variation = packet,
    )

    private fun move(x: Float = 41.5f, pressure: Float = 1f) {
        assertTrue(Core.moveStroke(floatArrayOf(x, 24.5f, pressure), 1))
    }

    private fun pixels(index: Int = 0) = IntArray(source.size).also { assertTrue(Core.readLayer(index, it)) }
    private fun preview() = IntArray(source.size).also { assertTrue(Core.render(it)) }

    @AfterTest fun close() = Core.closeDocument()

    @Test fun pickupDoesNotPaintAndTheWholeWetStrokeIsOneCancellableEdit() {
        open()
        val before = Core.info()
        assertTrue(begin(StampSmudge(colorRate = 1f)))
        assertContentEquals(source, preview())
        assertTrue(Core.endStroke())
        assertEquals(before, Core.info())
        assertTrue(begin())
        move()
        val live = preview()
        assertEquals(red, live[point])
        assertEquals(blue, live[point + 5])
        assertEquals(before.revision, Core.info().revision)
        Core.cancelStroke()
        assertContentEquals(source, preview())
        assertEquals(before, Core.info())
        assertTrue(begin(ink = -1))
        move()
        assertTrue(Core.endStroke())
        assertContentEquals(live, pixels())
        assertTrue(Core.undo())
        assertContentEquals(source, pixels())
        assertTrue(begin(StampSmudge(length = 0f)))
        move()
        assertTrue(Core.endStroke())
        assertTrue(Core.redo())
        assertContentEquals(live, pixels())
    }

    @Test fun smearTranslatesThePatchWhileDullingSamplesItsCenterOrAveragesAPremultipliedRegion() {
        val striped = IntArray(source.size) { if (it % width == 32) red else blue }
        fun sample(settings: StampSmudge, input: IntArray = striped): IntArray {
            open(input)
            assertTrue(begin(settings))
            move()
            assertTrue(Core.endStroke())
            return pixels()
        }
        val smear = sample(StampSmudge())
        assertEquals(red, smear[point])
        assertEquals(blue, smear[point + 1])
        val center = sample(dulling)
        assertEquals(red, center[point + 1])
        val average = sample(dulling.copy(radius = 1f))
        assertEquals(0xff1c00e3.toInt(), average[point])
        val transparent = IntArray(source.size) { if (it % width == 32) red else 0x0000ff00 }
        val visible = sample(dulling.copy(radius = 1f), transparent)
        assertEquals(0x1cff0000, visible[point])
    }

    @Test fun legacyAndModernMixingUseDifferentCoatAndTransferStrengths() {
        fun draw(wet: StampSmudge): Int {
            open()
            assertTrue(begin(wet))
            move()
            assertTrue(Core.endStroke())
            return pixels()[point]
        }
        assertEquals(0xffcc3300.toInt(), draw(StampSmudge(colorRate = 1f)))
        assertEquals(green, draw(StampSmudge(length = 0f, colorRate = 1f, useNewEngine = true)))
        assertEquals(0xffbf4000.toInt(), draw(StampSmudge(colorRate = .5f, useNewEngine = true)))
        assertEquals(0xffcc0033.toInt(), draw(dulling.copy(useNewEngine = true)))
    }

    @Test fun pressureCurvesModulateTheThreeWetChannelsAndAnEraserOverrideDepositsNoColor() {
        fun StampPreset.dip(channel: StampChannel) = withPressureCurve(
            channel, DynamicOptionConfig(
                channel.name, enabled = true,
                points = listOf(CurvePoint(0f, 1f), CurvePoint(.5f, 0f), CurvePoint(1f, 1f)),
            ),
        )
        fun draw(preset: StampPreset, samples: IntArray = source): Int {
            open(samples)
            assertTrue(begin(preset = preset, pressure = .5f))
            move(pressure = .5f)
            assertTrue(Core.endStroke())
            return pixels()[point]
        }
        val coat = brush.copy(smudge = StampSmudge(colorRate = 1f))
        assertEquals(blue, draw(coat.dip(StampChannel.SmudgeRate)))
        assertEquals(red, draw(coat.dip(StampChannel.ColorRate)))
        val dynamic = brush.copy(smudge = dulling.copy(radius = 1f)).dip(StampChannel.SmudgeRadius)
        val striped = IntArray(source.size) { if (it % width == 32) red else blue }
        assertEquals(red, draw(dynamic, striped))
        val noPressure = dynamic.copy(input = dynamic.input.copy(pressureEnabled = false))
        assertEquals(0xff1c00e3.toInt(), draw(noPressure.forStroke(), striped))
        assertEquals(0, draw(dynamic.copy(eraser = true)))
    }

    @Test fun overlayReadsVisibleLayersOnlyAndRetainsItsOwnDabsAcrossPresentationBoundaries() {
        fun draw(merged: Boolean, stepByStep: Boolean): IntArray {
            open(source, clear)
            assertTrue(begin(StampSmudge(overlayMode = merged), step = .5f))
            if (stepByStep) {
                for (x in 37..145 step 9) {
                    move(x.toFloat())
                    preview()
                }
            }
            move(149.5f)
            assertTrue(Core.endStroke())
            assertContentEquals(source, pixels())
            return pixels(1)
        }
        assertContentEquals(clear, draw(false, false))
        val result = draw(true, false)
        assertEquals(red, result[point])
        assertEquals(red, result[point + 100])
        assertContentEquals(result, draw(true, true))
        assertTrue(Core.undo())
        assertContentEquals(clear, pixels(1))
        assertTrue(Core.redo())
        assertContentEquals(result, pixels(1))
        open(source, clear)
        assertTrue(Core.setLayerVisible(0, false))
        assertTrue(begin(StampSmudge(overlayMode = true)))
        move()
        assertTrue(Core.endStroke())
        assertContentEquals(clear, pixels(1))
    }

    @Test fun smearAlphaAndAlphaLockControlTransparentPickupAndDestination() {
        val transparent = IntArray(source.size) { if (it % width < 37) 0x00ff0000 else blue }
        for (copy in listOf(false, true)) {
            open(transparent)
            assertTrue(begin(StampSmudge(smearAlpha = copy)))
            move()
            assertTrue(Core.endStroke())
            assertEquals(if (copy) 0 else blue, pixels()[point])
        }
        val halfBlue = 0x400000ff
        val data = IntArray(source.size) { if (it % width < 37) red else if (it % width > 41) 0 else halfBlue }
        open(data)
        assertTrue(Core.setLayerAlphaLocked(0, true))
        assertTrue(begin())
        move()
        assertTrue(Core.endStroke())
        val edited = pixels()
        assertEquals(0x40ff0000, edited[point])
        assertEquals(0, edited[point + 1])
        assertTrue(data.indices.all { edited[it] ushr 24 == data[it] ushr 24 })
    }

    @Test fun repeatedDabsRespectOneFeatheredSelectionAndTheStrokeOpacityCap() {
        open(clear)
        assertTrue(Core.setSelection(30, 20, 80, 9))
        assertTrue(Core.adjustSelection(0, 0, 3))
        val selected = Core.info().selection
        val settings = StampSmudge(colorRate = 1f, useNewEngine = true)
        assertTrue(begin(settings, step = .1f, ink = 0x8000ff00.toInt()))
        move(154.5f)
        assertTrue(Core.endStroke())
        val result = pixels()
        assertEquals(128, result[point] ushr 24)
        assertTrue(result[point - 4 * width] ushr 24 in 1..127)
        assertEquals(0, result[point + 90])
        assertEquals(selected, Core.info().selection)
        assertTrue(result.all { it ushr 24 <= 128 })
    }

    @Test fun overlappingImpressionsAreTranslatedInBothDirectionsAndMirroredCopiesSampleTheirOwnSide() {
        val input = IntArray(source.size) {
            when (it % width) {
                in 0..36 -> red
                in width - 37 until width -> blue
                else -> 0
            }
        }
        open(input)
        val copies = floatArrayOf(-1f, 0f, width.toFloat(), 0f, 1f, 0f)
        assertTrue(begin(copies = copies, step = .25f))
        move(71f)
        assertTrue(Core.endStroke())
        val result = pixels()
        assertEquals(red, result[24 * width + 69])
        assertEquals(blue, result[25 * width - 70])
    }

    @Test fun invalidWetOptionsNeverEnterTheStroke() {
        open()
        val packet = assertNotNull(brush.stampPacket())
        assertEquals(26, packet.size)
        val invalid = buildList {
            add(packet.copyOf(25))
            add(packet.copyOf(27))
            for (i in 18..25) {
                add(packet.copyOf().apply { this[i] = Float.NaN })
                add(packet.copyOf().apply { this[i] = if (i == 22) 3.1f else 1.25f })
            }
            add(packet.copyOf().apply { this[18] = 288f })
        }
        for (data in invalid) {
            assertFalse(begin(packet = data))
            assertContentEquals(source, preview())
        }
        assertTrue(begin())
    }
}
