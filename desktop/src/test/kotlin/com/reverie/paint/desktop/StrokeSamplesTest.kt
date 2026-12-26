// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushSmoothing
import com.reverie.paint.model.PressureSmoothingMath
import com.reverie.paint.model.StrokeFilterOptions
import kotlin.test.*

class StrokeSamplesTest {
    @Test fun offUsesEventTimeForPressureAndPreservesCoordinates() {
        val filter = StrokeSamples()
        filter.begin(4f, 6f, .25f, 10L, BrushSmoothing(BrushSmoothing.OFF), .5f, 2f, 1.5f)
        assertTrue(filter.sample(5f, 9f, 1f, 31L))
        assertEquals(5f, filter.x)
        assertEquals(9f, filter.y)
        assertEquals(PressureSmoothingMath.step(.25, 1.0, .5f, 21L).toFloat(), filter.p)
        filter.finish { _, _, _ -> fail("An unfiltered stroke never has a tail") }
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
}
