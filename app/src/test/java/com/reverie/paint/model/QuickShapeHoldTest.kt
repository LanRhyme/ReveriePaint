/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.atan2

class QuickShapeHoldTest {
    private val center = Point2D(30f, 40f)
    private val start = Point2D(50f, 40f)
    private val oval = QuickShapeResult(QuickShapeType.ELLIPSE, emptyList(), center, 20f, 10f)

    @Test
    fun `drag scales and rotates around the original center without accumulating changes`() {
        val target = Point2D(30f, 80f)
        val result = QuickShapeHold.transform(oval, start, target, false, false)
        assertEquals(center, result.center)
        assertEquals(40f, result.radiusX, 0.001f)
        assertEquals(20f, result.radiusY, 0.001f)
        assertEquals(90.0, Math.toDegrees(result.rotationRad.toDouble()), 0.001)
        assertEquals(oval, QuickShapeHold.transform(oval, start, start, false, false))
    }

    @Test
    fun `line stays anchored and magnetic rotation works on both sides of zero`() {
        val line = QuickShapeResult(QuickShapeType.LINE, listOf(center, start), (center + start) / 2f)
        for (sign in listOf(-1f, 1f)) {
            val target = Point2D(60f, 40f + sign * 9f)
            val free = QuickShapeHold.transform(line, start, target, false, false)
            assertEquals(listOf(center, target), free.points)
            val result = QuickShapeHold.transform(line, start, target, true, false)
            val d = result.points.last() - center
            assertEquals(center, result.points.first())
            assertEquals(15.0 * sign, Math.toDegrees(atan2(d.y, d.x).toDouble()), 0.001)
            assertEquals(center.distanceTo(target), center.distanceTo(result.points.last()), 0.001f)
        }
    }

    @Test
    fun `second finger regularizes oval and rotates square to an absolute increment`() {
        val circle = QuickShapeHold.transform(oval, start, start, true, false)
        assertEquals(QuickShapeType.CIRCLE, circle.type)
        assertEquals(circle.radiusX, circle.radiusY, 0f)
        val box = oval.copy(type = QuickShapeType.RECTANGLE, rotationRad = 0.32f)
        val square = QuickShapeHold.transform(box, start, start, true, false)
        assertEquals(15.0, Math.toDegrees(square.rotationRad.toDouble()), 0.001)
        assertEquals(square.radiusX, square.radiusY, 0f)
        assertTrue(center.distanceTo(square.center) < 0.001f)
    }

    @Test
    fun `equilateral constraint preserves winding and centroid`() {
        val vertices = listOf(Point2D(10f, 20f), Point2D(70f, 30f), Point2D(10f, 70f))
        for (order in listOf(vertices, vertices.reversed())) {
            val triangle = QuickShapeResult(QuickShapeType.TRIANGLE, order, center)
            val result = QuickShapeHold.transform(triangle, start, start, true, false)
            assertEquals(center, result.center)
            val (a, b, c) = result.points
            assertEquals(a.distanceTo(b), b.distanceTo(c), 0.001f)
            assertEquals(a.distanceTo(b), c.distanceTo(a), 0.001f)
            assertEquals(order == vertices, (b - a).x * (c - a).y > (b - a).y * (c - a).x)
        }
    }

    @Test
    fun `stationary center and invalid samples do not corrupt the draft`() {
        assertEquals(oval, QuickShapeHold.transform(oval, center, start, false, false))
        assertEquals(oval, QuickShapeHold.transform(oval, start, Point2D(Float.NaN, 2f), false, false))
    }

    @Test
    fun `circle handles sit on the outline and resize both axes without rotation`() {
        val circle = QuickShapeHold.regularize(oval)
        assertEquals(-1, QuickShapeGeometry.rotationHandle(circle))
        val handles = QuickShapeGeometry.handles(circle)
        assertEquals(4, handles.size)
        handles.forEachIndexed { i, point ->
            assertEquals(circle.radiusX, point.distanceTo(center), 0.001f)
            val moved = QuickShapeGeometry.drag(circle, i, point, point + (point - center))
            assertEquals(2f * circle.radiusX, moved.radiusX, 0.001f)
            assertEquals(moved.radiusX, moved.radiusY, 0f)
        }
    }

    @Test
    fun `dragging rotated ellipse axes changes only one radius`() {
        val rotated = oval.copy(rotationRad = 0.5f)
        val handles = QuickShapeGeometry.handles(rotated)
        for (i in listOf(0, 2, 3, 4)) {
            val p = handles[i]
            val moved = QuickShapeGeometry.drag(rotated, i, p, p + (p - center))
            assertEquals(if (i == 0 || i == 3) 40f else 20f, moved.radiusX, 0.001f)
            assertEquals(if (i == 2 || i == 4) 20f else 10f, moved.radiusY, 0.001f)
        }
    }
}
