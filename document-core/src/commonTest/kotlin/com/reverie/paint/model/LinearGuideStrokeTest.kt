// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import kotlin.math.abs
import kotlin.test.*

class LinearGuideStrokeTest {
    @Test fun symmetryBasisMatchesAndroidPointsIncludingRotatedOffsetOrigins() {
        for (type in SymmetryType.entries) for (rays in listOf(2, 7, 36)) {
            val config = DrawingGuideConfig(
                mode = GuideMode.SYMMETRY, assistedDrawing = true, symmetryType = type,
                symmetryRayCount = rays, symmetryRotationDeg = 39.25f, symmetryCenterX = .91f, symmetryCenterY = .14f,
            )
            val copies = assertNotNull(config.symmetryTransforms(8192, 2048))
            val x = FloatArray(71)
            val y = FloatArray(71)
            val count = config.writeSymmetricPoints(6743.5f, 130.25f, 8192, 2048, x, y)
            assertEquals(count * 6, copies.size)
            repeat(count) { index ->
                val i = index * 6
                val col = copies[i] * 6743.5f + copies[i + 1] * 130.25f + copies[i + 2]
                val row = copies[i + 3] * 6743.5f + copies[i + 4] * 130.25f + copies[i + 5]
                assertEquals(x[index], col, .005f)
                assertEquals(y[index], row, .005f)
                val det = copies[i] * copies[i + 4] - copies[i + 1] * copies[i + 3]
                assertEquals(1f, abs(det), .0001f)
                assertEquals(config.isSymmetricBranchReflected(index), det < 0)
            }
            assertNull(config.copy(assistedDrawing = false).symmetryTransforms(20, 20))
        }
    }

    @Test fun locksDirectionInDpAndHonorsShortDragsWithoutConvertingJitterToLines() {
        val config = DrawingGuideConfig(mode = GuideMode.GRID_2D, assistedDrawing = true)
        fun stroke(scale: Float) = LinearGuideStroke(config, Point2D(3f, 5f), 300, 100, scale)
        val tap = stroke(.5f)
        assertFalse(tap.sample(6f, 5f))
        assertFalse(tap.finish())
        val short = stroke(.5f)
        assertFalse(short.sample(5f, 12f))
        assertTrue(short.finish())
        assertEquals(3f, short.x)
        assertEquals(12f, short.y)
        val line = stroke(2f)
        assertTrue(line.sample(6f, 6f))
        assertTrue(line.sample(7f, 52f))
        assertEquals(5f, line.y)
        assertEquals(7f, line.x)
        assertFalse(line.finish())
    }

    @Test fun perspectiveProjectsThroughVanishingPointAndIsometricKeepsThirtyDegreeAxis() {
        val origin = Point2D(10f, 10f)
        val config = DrawingGuideConfig(
            mode = GuideMode.PERSPECTIVE, assistedDrawing = true,
            perspectiveVanishingPoints = listOf(Point2D(50f, 50f)),
        )
        val perspective = LinearGuideStroke(config, origin, 100, 100, 1f)
        assertTrue(perspective.sample(20f, 21f))
        assertEquals(perspective.x, perspective.y, .001f)
        val iso = LinearGuideStroke(config.copy(mode = GuideMode.ISOMETRIC), origin, 100, 100, 1f)
        assertTrue(iso.sample(60f, 40f))
        assertEquals(.57735f, (iso.y - origin.y) / (iso.x - origin.x), .001f)
    }
}
