/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.*
import org.junit.Test

class AnimationMotionModelTest {
    private val a = LayerPose(2, px = 25f, py = 15f)
    private val b = a.copy(frame = 12, tx = 120f, ty = -40f, angle = 360f, scale = 2f)
    private val model = AnimationMotionModel

    @Test fun `interpolation clamps before and after and preserves full turns`() {
        val keys = listOf(a, b)
        assertEquals(a.copy(frame = 0), model.at(keys, 0))
        assertEquals(b.copy(frame = 23), model.at(keys, 23))
        assertEquals(LayerPose(7, 60f, -20f, 1.5f, 180f, 25f, 15f), model.at(keys, 7))
        assertNull(model.at(emptyList(), 5))
    }

    @Test fun `outgoing curve is owned by the earlier key`() {
        for ((i, expected) in listOf(0.2f, 0.04f, 0.36f, 0.104f, 0f).withIndex()) {
            val keys = listOf(a.copy(ease = MotionEase.entries[i]), b)
            assertEquals(expected * 120f, model.at(keys, 4)!!.tx, 0.0001f)
            assertEquals(b, model.at(keys, 12))
        }
    }

    @Test fun `reanchoring a nested rotated object leaves its artwork fixed`() {
        val child = b.copy(angle = 37f)
        val group = a.copy(angle = -83f, scale = 0.5f)
        val p = Point2D(3f, 43f)
        val target = Point2D(170f, 90f)
        val edited = child.anchorAt(group.inverse(target))
        assertTrue(group.map(child.map(p)).distanceTo(group.map(edited.map(p))) < 0.001f)
        assertTrue(group.map(edited.map(Point2D(edited.px, edited.py))).distanceTo(target) < 0.001f)
    }

    @Test fun `project payload is sorted deduplicated and safe to remove`() {
        val keys = model.edit(listOf(b), 2, a)
        val edited = model.edit(keys, 2, a.copy(ease = MotionEase.HOLD))
        val bytes = model.encode(edited)
        assertEquals(65, bytes.size)
        assertEquals(edited, model.decode(bytes))
        assertEquals(listOf(b), model.edit(edited, 2, null))
        assertTrue(model.encode(model.edit(listOf(b), 12, null)).isEmpty())
        assertTrue(model.decode(bytes.copyOf(64)).isEmpty())
        assertTrue(model.decode(model.encode(listOf(b, a))).isEmpty())
        assertTrue(model.decode(model.encode(listOf(a.copy(tx = Float.NaN)))).isEmpty())
        assertTrue(model.decode(model.encode(listOf(b.copy(scale = 0f)))).isEmpty())
    }

    @Test fun `custom easing solves horizontal time and handles stationary tangents`() {
        // At u = 0.5, x = u^3 = 0.125 and y = 1 - (1-u)^3 = 0.875.
        val curve = MotionBezier(0f, 1f, 0f, 1f)
        assertEquals(0.875f, curve.map(0.125), 0.00001f)
        val crossed = MotionBezier(1f, 0f, 0f, 1f)
        assertEquals(0.5f, crossed.map(0.5), 0f)
        for (c in listOf(curve, crossed, MotionBezier.Default, MotionBezier(0f, 0f, 1f, 1f))) {
            assertEquals(0f, c.map(0.0), 0f)
            assertEquals(1f, c.map(1.0), 0f)
            val samples = (0..100).map { c.map(it / 100.0) }
            assertTrue(samples.zipWithNext().all { (x, y) -> y >= x })
        }
    }

    @Test fun `custom key persists with mixed presets and drives the whole outgoing segment`() {
        val start = a.copy(ease = MotionEase.CUSTOM, curve = MotionBezier(0f, 1f, 0f, 1f))
        val keys = listOf(start, b.copy(frame = 10), b.copy(frame = 20, ease = MotionEase.HOLD))
        val bytes = model.encode(keys)
        assertEquals(145, bytes.size)
        assertEquals(keys, model.decode(bytes))
        val p = model.at(model.decode(bytes), 3)!!
        assertEquals(105f, p.tx, 0.001f)
        assertEquals(315f, p.angle, 0.001f)
        assertEquals(1.875f, p.scale, 0.001f)
        assertEquals(start.curve, p.curve)
        assertEquals(keys[1], model.at(keys, 10))
        assertEquals(1, model.encode(listOf(a, b))[0].toInt())
        assertTrue(model.decode(bytes.copyOf(144)).isEmpty())
        assertTrue(model.decode(bytes.copyOf().apply { this[0] = 3 }).isEmpty())
        assertTrue(model.decode(model.encode(listOf(start.copy(curve = MotionBezier(y2 = Float.NaN))))).isEmpty())
        assertTrue(model.decode(model.encode(listOf(start.copy(curve = MotionBezier(x1 = -1f))))).isEmpty())
        assertTrue(model.decode(model.encode(listOf(a)).apply { this[29] = 5 }).isEmpty())
    }
}
