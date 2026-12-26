// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.reverie.paint.model.GradientColorStop
import com.reverie.paint.studio.StudioTone.*
import kotlin.test.*

class StudioToneTest {
    @Test fun defaultsAreIdentityAndOpacityIsIndependentOfTheColorTransform() {
        val identity = IntArray(256) { 0xff000000.toInt() or (it * 0x010101) }
        for (effect in listOf(Curves(), Levels(), Exposure(), Balance(), Temperature())) {
            val tone = StudioTone(effect)
            assertFalse(tone.luminance)
            assertEquals(255, tone.opacity)
            assertContentEquals(identity, tone.table())
            assertContentEquals(identity, tone.copy(opacity = 0).table())
        }
        assertFailsWith<IllegalArgumentException> { StudioTone(opacity = -1) }
        assertFailsWith<IllegalArgumentException> { StudioTone(opacity = 256) }
        val table = StudioTone().table()
        table.fill(0)
        assertContentEquals(identity, StudioTone().table())
    }

    @Test fun preparedSplineMatchesAndroidIncludingUnsortedAndNearDuplicateControlPoints() {
        val points = mutableListOf(
            Offset(192f, 247f), Offset(0f, 8f), Offset(64.02f, 90f), Offset(255f, 194f), Offset(64f, 27f),
        )
        val spline = SteffenSpline(points)
        val lut = calculateMonotoneCubicSplineLUT(points)
        assertEquals(-408450572, lut.contentHashCode())
        assertEquals(27, lut[64].toInt() and 255)
        assertEquals(142, lut[128].toInt() and 255)
        assertEquals(247, lut[192].toInt() and 255)
        assertEquals(evaluateSteffenSpline(points, 121.25f), spline.evaluate(121.25f))
        points.clear()
        assertEquals(27f, spline.evaluate(64f))
        assertEquals(8f, spline.evaluate(-10f))
        assertEquals(194f, spline.evaluate(300f))
        assertEquals(64f, evaluateSteffenSpline(emptyList(), 64f))
        assertEquals(255f, evaluateSteffenSpline(listOf(Offset(15f, 500f)), 0f))
        assertEquals(16f, evaluateSteffenSpline(listOf(Offset.Unspecified), 16f))
    }

    @Test fun masterCurveIsAppliedBeforeEachColorChannel() {
        val inverse = listOf(Offset(0f, 255f), Offset(255f, 0f))
        val red = listOf(Offset(0f, 0f), Offset(255f, 128f))
        val blue = listOf(Offset(0f, 40f), Offset(255f, 40f))
        val table = StudioTone(Curves(listOf(inverse, red, identityCurve, blue))).table()
        assertEquals(0xff80ff28.toInt(), table.first())
        assertEquals(0xff407f28.toInt(), table[128])
        assertEquals(0xff000028.toInt(), table.last())
    }

    @Test fun gradientMatchesAndroidWithTransparentRgbRepeatedOffsetsAndInteriorEndpoints() {
        val stops = listOf(
            GradientColorStop(.75f, 0x933cb4f6.toInt()), GradientColorStop(.25f, 0x00223344),
            GradientColorStop(.75f, 0xff33dd77.toInt()), GradientColorStop(1f, 0xffcaba12.toInt()),
        )
        val tone = StudioTone(GradientMap(stops))
        assertTrue(tone.luminance)
        val table = tone.table()
        assertEquals(-2008394102, table.contentHashCode())
        assertEquals(0x00223344, table.first())
        assertEquals(0x4a2f749e, table[128])
        assertEquals(0xff35dd76.toInt(), table[192])
        assertContentEquals(table.reversedArray(), StudioTone(GradientMap(stops, reverse = true)).table())
        val other = stops.map { it.position to Color(it.colorArgb) }
        assertContentEquals(table, generateGradientLUTFromStops(other, false, { it.first }, { it.second }))
        assertContentEquals(StudioTone().table(), StudioTone(GradientMap(emptyList(), reverse = true)).table())
        assertTrue(StudioTone(GradientMap(stops.take(1))).table().all { it == stops.first().colorArgb })
    }

    @Test fun allEntriesMatchTheAndroidFilterKernels() {
        // Hashes are over 256 opaque grayscale inputs run through ReverieCoreFilterKernels.cpp.
        val fixtures = listOf(
            Levels(18f, 232f, 1.25f) to 2064598941,
            Levels(195f, 130f, .5f) to 1434055745,
            Exposure(1.5f, .875f) to 1329129918,
            Posterize(7) to -1059699370,
            Threshold(128) to 1196218369,
            Balance(-44.5f, 25f, 80.25f) to 683611630,
            Temperature(-37, -19) to 453247155,
        )
        for ((effect, hash) in fixtures) {
            val tone = StudioTone(effect, opacity = 96)
            assertEquals(effect is Threshold, tone.luminance)
            assertEquals(hash, tone.table().contentHashCode(), effect.toString())
        }
        assertEquals(0xff52939c.toInt(), StudioTone(Temperature(-37, -19)).table()[128])
        assertEquals(0xff7f7f7f.toInt(), StudioTone(Posterize(7)).table()[128])
    }

    @Test fun thresholdIncludesTheBoundaryAndPosterizationClampsToSupportedLevels() {
        val threshold = StudioTone.threshold(128)
        assertTrue(threshold.luminance)
        val table = threshold.table()
        for (i in 0..255) assertEquals(if (i < 128) 0xff000000.toInt() else -1, table[i])
        assertEquals(255, StudioTone.threshold(-1).table().count { it == -1 })
        assertEquals(1, StudioTone.threshold(256).table().count { it == -1 })
        assertEquals(2, StudioTone(Posterize(1)).table().distinct().size)
        assertEquals(32, StudioTone(Posterize(256)).table().distinct().size)
    }
}
