/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShapeTransformsTest {
    private fun assertPoint(expected: Point2D, actual: Point2D) {
        assertEquals(expected.x, actual.x, 0.002f)
        assertEquals(expected.y, actual.y, 0.002f)
    }

    @Test
    fun `rotated box preserves every selected pivot on resize and rotation`() {
        val box = ShapeBox(Point2D(103f, 72f), 80f, 42f, 37f)
        val down = box.point(ShapePivot.BOTTOM_RIGHT)
        val touch = Point2D(down.x + 30, down.y + 5)
        for (pivot in ShapePivot.entries) {
            val fixed = box.point(pivot)
            val resized = box.resize(pivot, ShapeHandleId.CORNER_BR, down, touch, false)
            assertPoint(fixed, resized.point(pivot))
            assertPoint(fixed, box.rotate(pivot, down, touch).point(pivot))
            assertPoint(fixed, box.resized(pivot, 80f, 80f).point(pivot))
        }
    }

    @Test
    fun `resize a concentric copy without drifting from the original center`() {
        val center = Point2D(130f, 100f)
        val box = ShapeBox(center, 80f, 80f, 0f)
        val result = box.resize(
            ShapePivot.CENTER, ShapeHandleId.CORNER_TL, box.first, Point2D(110f, 75f), true,
        )
        assertPoint(center, result.center)
        assertEquals(40f, result.width, 0.001f)
        assertEquals(result.width, result.height, 0.001f)
    }

    @Test
    fun `the selected edge constrains the shared dimension and ignores grab offset`() {
        val box = ShapeBox(Point2D(100f, 100f), 40f, 30f, 0f)
        val grab = Point2D(122f, 87f)
        val resized = box.resize(ShapePivot.TOP, ShapeHandleId.CORNER_TR, grab, grab + Point2D(8f, -4f), false)
        assertEquals(56f, resized.width, 0.001f)
        assertEquals(30f, resized.height, 0.001f)
        assertPoint(box.point(ShapePivot.TOP), resized.point(ShapePivot.TOP))
    }

    @Test
    fun `all shape transforms agree with pen symmetry on a rotated off-center guide`() {
        val point = Point2D(67f, 450f)
        for (type in SymmetryType.entries) {
            val guide = DrawingGuideConfig(
                mode = GuideMode.SYMMETRY, assistedDrawing = true, symmetryType = type,
                symmetryCenterX = 0.24f, symmetryCenterY = 0.62f, symmetryRotationDeg = 28f, symmetryRayCount = 7,
            )
            val expected = guide.computeSymmetricPoints(point, 1200, 800)
            val transforms = guide.shapeTransforms(1200, 800)
            assertEquals(guide.symmetryBranchCount(), transforms.size)
            transforms.forEachIndexed { i, m ->
                val mapped = Point2D(m[0] * point.x + m[1] * point.y + m[2], m[3] * point.x + m[4] * point.y + m[5])
                assertPoint(expected[i], mapped)
            }
        }
    }

    @Test
    fun `guide without assistance or valid canvas adds no branches`() {
        val guide = DrawingGuideConfig(mode = GuideMode.SYMMETRY)
        assertTrue(guide.shapeTransforms(400, 300).isEmpty())
        assertTrue(guide.copy(assistedDrawing = true).shapeTransforms(0, 300).isEmpty())
        assertTrue(guide.copy(mode = GuideMode.GRID_2D, assistedDrawing = true).shapeTransforms(400, 300).isEmpty())
    }
}
