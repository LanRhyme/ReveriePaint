// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.studio.StudioPreset
import com.reverie.paint.studio.home.PressureCurveSettings
import com.reverie.paint.model.BrushPressure
import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.PenTilt
import com.reverie.paint.model.PressureSmoothingMath
import com.reverie.paint.model.SpeedPressureSimulator
import com.reverie.paint.model.StrokeFilterOptions
import kotlin.test.*

class StrokeSamplesTest {
    @Test fun batchesAndSmoothingStartWithFreshAxesOnEachContact() {
        val axes = StrokeTilts()
        val first = PenTilt.of(-28f, 44f, 175f)
        val last = PenTilt.of(25f, -5f, -165f)
        axes[0] = first
        val shared = assertNotNull(axes.input)
        axes[0] = PenTilt.Upright
        assertNull(axes.input)
        axes[1] = last
        assertSame(shared, axes.input)
        assertContentEquals(floatArrayOf(0f, 0f, 25f, -5f), shared.copyOf(4))
        assertEquals(PenTilt.Upright, StrokeTilts.read(shared, 0))
        assertEquals(last, StrokeTilts.read(shared, 1))
        assertEquals(PenTilt.of(25f, -5f), StrokeTilts.read(shared.copyOf(4), 1))
        val filter = StrokeSamples()
        for (mode in BrushSmoothing.OFF..BrushSmoothing.STABILIZER) {
            val settings = BrushSmoothing(mode, .85, StrokeFilterOptions(samples = 15, mass = .7))
            filter.begin(1f, 1f, .7f, 100L, settings, .4f, .75f, 1.25f, tilt = first)
            assertEquals(first, filter.tilt)
            repeat(240) { filter.sample(1f + it, 1f + it / 2, .45f, 100L + it * 3, tilt = last) }
            assertEquals(last.x, filter.tilt.x, .01f)
            assertEquals(last.y, filter.tilt.y, .01f)
            assertEquals(last.rotation, filter.tilt.rotation, .01f)
            filter.finish { _, _, _ -> assertEquals(last.x, filter.tilt.x, .01f) }
            filter.begin(2f, 1f, .8f, 1300L, settings, .4f, .75f, 1.25f)
            assertEquals(PenTilt.Upright, filter.tilt)
        }
    }

    @Test fun tabletDetectionSurvivesFullPressureAndNeverSuppressesMouseOrTouchSimulation() {
        val samples = StrokeSamples()
        val off = BrushSmoothing(BrushSmoothing.OFF)
        fun press(p: Float, stylus: Boolean = true, fingerOnly: Boolean = true, speed: Float = 1f): Float {
            samples.begin(3f, 5f, p, 100L, off, 0f, 1f, 1f, speed, fingerOnly = fingerOnly, isStylus = stylus)
            return samples.p
        }
        assertEquals(.28f, press(1f))
        samples.sample(6f, 5f, .4f, 110L, isStylus = true)
        assertEquals(.4f, samples.p)
        samples.sample(8f, 5f, 1f, 120L, isStylus = true)
        assertEquals(1f, samples.p)
        assertEquals(1f, press(1f))
        assertEquals(.28f, press(1f, stylus = false))
        assertEquals(.14f, press(.5f, fingerOnly = false))
        assertEquals(.5f, press(.5f, speed = 0f))
    }

    @Test fun responseIsAppliedBeforeSmoothingAndFrozenUntilTheNextPress() {
        val curve = PressureCurveSettings().apply { select(1) }
        val samples = StrokeSamples()
        val settings = BrushSmoothing(BrushSmoothing.OFF)
        samples.begin(0f, 0f, .30f, 100L, settings, 0f, 1f, 1f, curve = curve.mapping)
        assertEquals(.65f, samples.p)
        curve.select(2)
        samples.sample(1f, 0f, .30f, 108L)
        assertEquals(.65f, samples.p)
        samples.begin(0f, 0f, .70f, 200L, settings, .5f, 1f, 1f, curve = curve.mapping)
        assertEquals(.35f, samples.p)
        samples.sample(2f, 2f, 1f, 220L)
        assertEquals(PressureSmoothingMath.step(.35f.toDouble(), 1.0, .5f, 20L).toFloat(), samples.p)
    }

    @Test fun offUsesEventTimeForPressureAndPreservesCoordinates() {
        val filter = StrokeSamples()
        filter.begin(4f, 6f, .25f, 10L, BrushSmoothing(BrushSmoothing.OFF), .5f, 2f, 1.5f)
        assertTrue(filter.sample(5f, 9f, 1f, 31L))
        assertEquals(5f, filter.x)
        assertEquals(9f, filter.y)
        assertEquals(PressureSmoothingMath.step(.25, 1.0, .5f, 21L).toFloat(), filter.p)
        filter.finish { _, _, _ -> fail("An unfiltered stroke never has a tail") }
    }

    @Test fun simulatedPressureMatchesAndroidInScreenDpAndResetsOnEachPress() {
        val baseline = SpeedPressureSimulator()
        val samples = StrokeSamples()
        val settings = BrushSmoothing(BrushSmoothing.OFF)
        for ((zoom, density) in listOf(1f to 1f, 3f to 1.5f, .5f to 2f)) {
            samples.begin(0f, 0f, 1f, 100L, settings, 0f, zoom, density, 1f)
            assertEquals(baseline.beginStroke(1.0, 100L).toFloat(), samples.p)
            var dp = 0f
            for (step in 1..120) {
                val time = 100L + step * 8L
                val delta = if (step < 60) 14f else 1f
                dp += delta
                samples.sample(dp * density / zoom, 0f, 1f, time)
                assertEquals(baseline.onMove(delta.toDouble(), time, 1.0).toFloat(), samples.p, .00001f)
            }
        }
        samples.begin(0f, 0f, .75f, 100L, settings, 0f, 1f, 1f)
        assertEquals(.75f, samples.p)
        samples.sample(100f, 50f, 1f, 108L)
        assertEquals(1f, samples.p)
    }

    @Test fun everyFreehandFilterFinishesAtReleaseAndResetsBeforeTheNextContact() {
        val filter = StrokeSamples()
        for (mode in BrushSmoothing.BASIC..BrushSmoothing.STABILIZER) {
            val settings = BrushSmoothing(mode, .85, StrokeFilterOptions(samples = 15, mass = .7))
            filter.begin(1f, 1f, .7f, 100L, settings, .4f, .75f, 1.25f)
            assertEquals(1f, filter.x)
            repeat(240) {
                filter.sample(1f + it, 1f + it / 2, .45f, 100L + it * 3)
                assertTrue(filter.x.isFinite() && filter.y.isFinite() && filter.p in 0f..1f)
            }
            filter.sample(310f, 192f, .5f, 830L)
            var lastX = filter.x
            var lastY = filter.y
            var count = 0
            filter.finish { x, y, pressure ->
                lastX = x
                lastY = y
                assertTrue(pressure in 0f..1f)
                count++
            }
            assertTrue(count in 0..3)
            assertEquals(310f, lastX, .501f)
            assertEquals(192f, lastY, .501f)
        }
    }

    @Test fun presetTaperUsesLastDirectionAndBrushDiameterThenResetsOnNextPress() {
        val samples = StrokeSamples()
        val off = BrushSmoothing(BrushSmoothing.OFF)
        samples.begin(0f, 0f, 1f, 0L, off, 0f, 1f, 1f, taper = .5f, diameter = 40f)
        samples.sample(3f, 4f, 1f, 8L)
        var lastX = samples.x
        var lastY = samples.y
        var lastP = samples.p
        var count = 0
        samples.finish { x, y, p ->
            count++
            assertTrue(p in .05f..lastP)
            lastX = x
            lastY = y
            lastP = p
        }
        assertEquals(3, count)
        assertEquals(12f, lastX, .001f)
        assertEquals(16f, lastY, .001f)
        samples.begin(1f, 1f, 1f, 100L, off, 0f, 1f, 1f, taper = 1f, diameter = 40f)
        samples.finish { _, _, _ -> fail("A tap must not inherit the previous stroke direction") }
    }

    @Test fun streamlineAndTaperShareTheAndroidTailBudgetAndRespectPixelMode() {
        val samples = StrokeSamples()
        val preset = StudioPreset("ink.kpp", 1f, 0f, .1f, streamline = .95f)
        val off = BrushSmoothing(BrushSmoothing.OFF)
        assertEquals(off, preset.effectiveSmoothing(off))
        val basic = preset.effectiveSmoothing(BrushSmoothing())
        samples.begin(0f, 5f, 1f, 1L, basic, 0f, 1f, 1f, taper = 1f, diameter = 20f)
        samples.sample(100f, 5f, 1f, 9L)
        assertTrue(samples.x < 100f)
        var count = 0
        var lastX = samples.x
        samples.finish { x, _, _ ->
            count++
            lastX = x
        }
        assertEquals(3, count)
        assertEquals(115f, lastX, .501f)
        val pixel = BrushSmoothing(BrushSmoothing.PIXEL)
        samples.begin(0f, 5f, 1f, 12L, preset.effectiveSmoothing(pixel), 0f, 1f, 1f, taper = 1f, diameter = 20f)
        samples.sample(9.1f, 5.3f, 1f, 20L)
        lastX = samples.x
        samples.finish { x, _, _ -> lastX = x }
        assertEquals(9.5f, lastX)
    }

    @Test fun noTailWhenStabilizerFinishIsDisabledAndPixelFilterCentersTheLastCell() {
        val filter = StrokeSamples()
        val options = StrokeFilterOptions(finishCurve = false)
        val config = BrushSmoothing(BrushSmoothing.STABILIZER, options = options)
        filter.begin(5f, 5f, 1f, 0L, config, 0f, 1f, 1f)
        filter.sample(300f, 5f, 1f, 0L)
        filter.finish { _, _, _ -> fail("Disabled finish must leave the tail untouched") }
        filter.begin(.23f, .3f, .8f, 0L, BrushSmoothing(BrushSmoothing.PIXEL), 0f, 1f, 1f)
        assertEquals(.5f, filter.x)
        assertEquals(.5f, filter.y)
        filter.sample(3.21f, 2.77f, 1f, 4L)
        var lastX = filter.x
        var lastY = filter.y
        filter.finish { x, y, _ ->
            lastX = x
            lastY = y
        }
        assertEquals(3.5f, lastX)
        assertEquals(2.5f, lastY)
    }

    @Test fun brushResponseFollowsGlobalInputBeforeSmoothingAndDisabledPressureBypassesBoth() {
        val samples = StrokeSamples()
        val settings = BrushSmoothing(BrushSmoothing.OFF)
        val global = PressureCurveSettings().apply { select(1) }
        val soft = BrushPressure(curve = 1)
        samples.begin(0f, 0f, .30f, 100L, settings, .5f, 1f, 1f, curve = global.mapping, brushPressure = soft)
        val first = Math.pow(.65f.toDouble(), .6)
        assertEquals(first.toFloat(), samples.p)
        assertTrue(samples.sample(3f, 4f, 1f, 120L))
        assertEquals(PressureSmoothingMath.step(first, 1.0, .5f, 20L).toFloat(), samples.p)

        val disabled = soft.copy(enabled = false)
        samples.begin(0f, 0f, .30f, 150L, settings, .7f, 1f, 1f, 1f, global.mapping, brushPressure = disabled)
        assertEquals(1f, samples.p)
        for (step in 1..120) {
            assertTrue(samples.sample(12f * step, 1f, .1f, 150L + 8L * step))
            assertEquals(1f, samples.p)
        }

        // A quick raster brush after leaving the preset must not inherit its calibration.
        samples.begin(0f, 0f, .25f, 1200L, settings, 0f, 1f, 1f)
        assertEquals(.25f, samples.p)
        samples.begin(0f, 0f, .30f, 1300L, settings, 0f, 1f, 1f, curve = global.mapping)
        assertEquals(.65f, samples.p)
        samples.begin(0f, 0f, .25f, 1400L, settings, 0f, 1f, 1f, brushPressure = BrushPressure(curve = 3))
        assertEquals(.15625f, samples.p)
    }
}
