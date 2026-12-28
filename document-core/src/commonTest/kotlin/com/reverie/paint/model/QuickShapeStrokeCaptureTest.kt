// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.test.*

class QuickShapeStrokeCaptureTest {
    private fun line(count: Int = 7) = QuickShapeStrokeCapture().apply {
        begin(20f, 40f, 1000L)
        repeat(count) { i -> append(10f + i * 8f, 15f, (i + 1) * .1f, .25f, -.3f) }
    }

    @Test fun screenDistanceAndSlopAreDensityIndependentAndJitterDoesNotRestartTheTimer() {
        for (density in listOf(1f, 1.5f, 2f)) {
            val capture = line()
            assertFalse(capture.movedOnScreen(20f + 5f * density, 40f, 1050L, density))
            assertTrue(capture.movedOnScreen(20f + 24f * density, 40f, 1100L, density))
            assertFalse(capture.ready(1600L, density))
            // Return to the initial screen position. The path travelled is now exactly 48 dp.
            assertTrue(capture.movedOnScreen(20f, 40f, 1700L, density))
            assertFalse(capture.movedOnScreen(20f, 40f + density, 2149L, density))
            assertFalse(capture.ready(2149L, density))
            assertTrue(capture.ready(2150L, density))
            assertEquals(1700L, capture.lastMovementMs)
        }
    }

    @Test fun earlyOrStaleCallbacksMustRespectTheLatestMovementAndDelayLimits() {
        val capture = line()
        assertTrue(capture.movedOnScreen(100f, 40f, 1200L, 1f))
        assertFalse(capture.ready(1349L, 1f, 0))
        assertTrue(capture.ready(1350L, 1f, 0))
        assertTrue(capture.movedOnScreen(120f, 40f, 1600L, 1f))
        assertFalse(capture.ready(1650L, 1f))
        assertFalse(capture.ready(2799L, 1f, Int.MAX_VALUE))
        assertTrue(capture.ready(2800L, 1f, Int.MAX_VALUE))
        assertFalse(capture.ready(2800L, 0f))
        assertFalse(capture.ready(2800L, Float.NaN))
    }

    @Test fun aShortOrMalformedStrokeCannotTakeOverAndTheNextStrokeStartsClean() {
        val capture = line(count = 5)
        capture.movedOnScreen(100f, 40f, 1050L, 1f)
        assertFalse(capture.ready(1500L, 1f))
        assertNull(capture.recognize())
        capture.append(52f, 15f, .5f, 0f, 0f)
        assertTrue(capture.ready(1500L, 1f))
        capture.append(60f, 15f, .5f, Float.NaN, 0f)
        assertFalse(capture.ready(1500L, 1f))
        assertNull(capture.recognize())
        capture.begin(0f, 0f, 1600L)
        assertFalse(capture.overflowed)
        assertEquals(0, capture.count)
        assertEquals(0f, capture.travelled)
        assertFalse(capture.ready(3000L, 1f))
    }

    @Test fun movingAHeldLinePreservesItsSourceStrokeAndReplaysEditedGeometryAndPressure() {
        val capture = line()
        val original = capture.snapshot()
        val fitted = assertNotNull(capture.recognize())
        assertEquals(QuickShapeType.LINE, fitted.type)
        val edited = QuickShapeHold.transform(fitted, Point2D(58f, 15f), Point2D(10f, 63f), false, false)
        val samples = QuickShapeReplay.samples(original, edited, perPointPressure = true, recognized = fitted)
        assertTrue(samples.size >= 12)
        assertEquals(0, samples.size % 6)
        assertEquals(10f, samples[0], .001f)
        assertEquals(15f, samples[1], .001f)
        assertEquals(.1f, samples[2], .001f)
        assertEquals(10f, samples[samples.size - 6], .001f)
        assertEquals(63f, samples[samples.size - 5], .001f)
        assertEquals(.7f, samples[samples.size - 4], .001f)
        assertContentEquals(original, capture.snapshot())
        capture.begin(0f, 0f, 2000L)
        assertEquals(58f, original[original.size - 6])
    }
}
