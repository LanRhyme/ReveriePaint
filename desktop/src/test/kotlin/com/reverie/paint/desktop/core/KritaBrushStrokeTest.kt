// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop.core

import com.reverie.paint.desktop.core.ReverieCoreBridge as Core
import com.reverie.paint.studio.PresetDynamics
import kotlin.test.*

class KritaBrushStrokeTest {
    @AfterTest fun close() = Core.closeDocument()

    private fun prepare(name: String = "Basic_circle.kpp"): String {
        assertTrue(Core.newDocument(128, 64, 0))
        assertNotNull(Core.loadKritaPreset(name))
        return assertNotNull(Core.presetDynamics())
    }

    private fun draw(options: String, pressure: Float = 1f, angle: Float = 0f): IntArray {
        assertTrue(Core.setPresetDynamics(options), options)
        assertTrue(
            Core.beginPresetStroke(
                30f, 32f, pressure, 0xff7f40cc.toInt(), 14f, 1f, angle, .7f, false, floatArrayOf(),
            ),
        )
        assertTrue(Core.moveStroke(floatArrayOf(62f, 32f, pressure, 98f, 32f, pressure), 2))
        assertTrue(Core.endStroke())
        val result = IntArray(128 * 64)
        assertTrue(Core.readLayer(0, result))
        assertTrue(result.any { it != 0 }, options)
        assertTrue(Core.undo())
        assertEquals(0, Core.pick(30, 32) ushr 24)
        return result
    }

    private fun timedInk(options: String, dt: Int, stationary: Boolean = false): Long {
        assertTrue(Core.setPresetDynamics("mask=-1\n@PaintingMode=1\n$options"))
        val flow = if (stationary) .1f else 1f
        assertTrue(Core.beginPresetStroke(16f, 32f, 1f, -1, 16f, flow, 0f, .1f, false, floatArrayOf()))
        val points = FloatArray(12) { i ->
            when (i % 3) {
                0 -> if (stationary) 16f else 16f + 24f * (1 + i / 3)
                1 -> 32f
                else -> 1f
            }
        }
        assertFalse(Core.moveStroke(points, 4, intArrayOf(10, 20)))
        assertFalse(Core.moveStroke(points, 4, intArrayOf(4, 6, 5, 9)))
        assertTrue(Core.moveStroke(points, 4, IntArray(4) { (it + 1) * dt }))
        assertTrue(Core.endStroke())
        val pixels = IntArray(128 * 64)
        assertTrue(Core.readLayer(0, pixels))
        assertTrue(Core.undo())
        return pixels.sumOf { (it ushr 24).toLong() }
    }

    @Test fun pointerTimeControlsSizeSpeedAndTimeSensorsAcrossTheSamePath() {
        if (!Core.hasKritaBrushes()) return
        val original = prepare()
        assertTrue("@SpeedSize=0" in original)
        assertEquals(timedInk("@SpeedSize=0", 1), timedInk("@SpeedSize=0", 60))
        val speed = "@SpeedSize=1\nSize|1|pressure|1|0,0;1,1;"
        assertTrue(timedInk(speed, 1) < timedInk(speed, 60))
        val fade = "Opacity|1|time|1|0,1;1,0.1;"
        val velocity = "Opacity|1|speed|1|0,1;1,0.1;"
        assertTrue(timedInk(fade, 1) > timedInk(fade, 60))
        assertTrue(timedInk(velocity, 1) < timedInk(velocity, 60))
        assertFalse(Core.setPresetDynamics("mask=-1\n@SpeedSize=1.1"))
        assertEquals(original, Core.presetDynamics())
    }

    @Test fun stationaryAirbrushBuildsInkAtTheRequestedRateWithoutChangingTheFactoryPreset() {
        if (!Core.hasKritaBrushes()) return
        val original = prepare()
        assertTrue("@Airbrush=0" in original)
        val off = timedInk("@Airbrush=0", 50, true)
        val slow = "@Airbrush=1\n@AirbrushRate=10"
        val fast = "@Airbrush=1\n@AirbrushRate=120"
        assertEquals(off, timedInk(slow, 10, true))
        val ink = timedInk(slow, 50, true)
        assertTrue(ink > off)
        assertTrue(timedInk(fast, 50, true) > ink)
        for (bad in listOf("@Airbrush=2", "@AirbrushRate=0", "@AirbrushRate=121", "@AirbrushRate=NaN")) {
            assertFalse(Core.setPresetDynamics("mask=-1\n$bad"))
        }
        assertEquals(original, Core.presetDynamics())
    }

    @Test fun editedSpacingScatterAndSizeJitterAffectTheStrokeWithoutMutatingTheFactoryTip() {
        if (!Core.hasKritaBrushes()) return
        val original = prepare()
        assertTrue("@StrokeAuto=1" in original)
        val automatic = draw("")
        val manual = "mask=-1\n@StrokeAuto=0"
        val spaced = draw(manual)
        assertFalse(automatic.contentEquals(spaced))
        val flat = "$manual\n@TipRatio=0.3"
        assertFalse(draw(flat, angle = 90f).contentEquals(draw("$flat\n@StrokeIsotropic=1", angle = 90f)))
        val scattered = draw("$manual\n@TipScatter=1\n@StrokeAxisX=0")
        assertTrue(scattered.indices.any { scattered[it] != 0 && it / 128 !in 25..39 })
        val jittered = draw("$manual\n@SizeJitter=0.9")
        assertTrue(jittered.count { it != 0 } < spaced.count { it != 0 })
        assertFalse(Core.setPresetDynamics("mask=-1\n@StrokeAuto=2"))
        assertFalse(Core.setPresetDynamics("mask=-1\n@SizeJitter=NaN"))
        assertEquals(original, Core.presetDynamics())
        assertContentEquals(automatic, draw(""))
    }

    @Test fun smudgeCanEnableJitterEvenIfThePresetOmittedItsSensor() {
        if (!Core.hasKritaBrushes()) return
        val original = prepare("Basic_mix.kpp")
        val options = PresetDynamics.load(original)
        assertTrue(listOf("h", "s", "v").all { it in options.options })
        val untouched = draw("")
        val random = "mask=-1\n@HueJitter=0.8\nh|1|fuzzy|1.0|0.0,0.0;1.0,1.0;"
        val edited = draw(random)
        assertTrue(edited.indices.any { (edited[it] and 0xffffff) != (untouched[it] and 0xffffff) })
        assertEquals(original, Core.presetDynamics())
    }

    @Test fun gradientTipsAndTexturesReadTheStrokeBackgroundWithoutChangingPlainInk() {
        if (!Core.hasKritaBrushes()) return
        val original = prepare()
        val plain = draw("")
        for (options in listOf(
            "@Tip=3_rake.png\n@TipApplication=3",
            "@Texture=1\n@Pattern=01_canvas.png\n@TextureMode=3",
        )) {
            val preset = PresetDynamics.load(original, PresetDynamics.restore("mask=-1\n$options"))
            val red = draw(preset.encodedForStroke(0xffff0000.toInt()))
            val blue = draw(preset.encodedForStroke(0xff0000ff.toInt()))
            assertFalse(red.contentEquals(blue), options)
            assertEquals(original, Core.presetDynamics())
        }
        assertContentEquals(plain, draw(""))
    }

    @Test fun colorSourcesPressureAndSecondaryColorUseTheActualPaintOpAndDoNotLeak() {
        if (!Core.hasKritaBrushes()) return
        val original = prepare()
        assertTrue("@ColorSource=plain" in original)
        val plain = draw("")
        val center = 30 + 32 * 128
        assertEquals(0xff7f40cc.toInt(), plain[center])
        val red = 0xffff0000.toInt()
        fun withSecondary(override: String): String {
            val preset = PresetDynamics.load(original, PresetDynamics.restore("mask=-1\n@$override"))
            return preset.encodedForStroke(red)
        }
        assertEquals(red, draw(withSecondary("SecondaryMix=1"))[center])
        assertEquals(red, draw(withSecondary("ColorSource=gradient"))[center])
        val pressure = withSecondary("PressureMix=1")
        assertEquals(plain[center], draw(pressure)[center])
        assertTrue(draw(pressure, .25f)[center] and 255 < 80)
        assertTrue(draw("mask=-1\n@ColorDarken=0.8")[center] and 255 < 55)
        for (mode in listOf("uniform_random", "total_random", "pattern", "pattern_locked")) {
            assertFalse(plain.contentEquals(draw("mask=-1\n@ColorSource=$mode")), mode)
        }
        for (channel in listOf("HueJitter", "SatJitter", "ValJitter")) {
            assertFalse(plain.contentEquals(draw("mask=-1\n@$channel=0.8")), channel)
        }
        assertFalse(Core.setPresetDynamics("mask=-1\n@ColorSource=external"))
        assertFalse(Core.setPresetDynamics("mask=-1\n@SecondaryMix=-1"))
        assertFalse(Core.setPresetDynamics("mask=-1\n@MixColor=16777216"))
        assertEquals(original, Core.presetDynamics())
        assertContentEquals(plain, draw(""))
    }
}
