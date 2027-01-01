// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.reverie.paint.model.TransformShape
import kotlin.math.abs
import kotlin.test.*

class PaintingTransformDragTest {
    private val bounds = Rect(10f, 20f, 110f, 100f)
    private val pose = TransformPose(bounds, 1f, 1f, 0f, Offset.Zero, TransformShape())

    @Test fun shrinkingAMirroredFrameAtTheScaleLimitStillProducesAValidTransform() {
        val original = pose.copy(scaleX = -2.35f, scaleY = 2.35f, scaleRange = .01f..16f)
        for (uniform in listOf(false, true)) {
            val minimum = original.scaledBy(0f, 0f, uniform)
            assertEquals(-.01f, minimum.scaleX)
            assertEquals(.01f, minimum.scaleY)
            assertTrue(StudioTransform().placed(minimum).valid)
            val crossed = original.scaledBy(-.00001f, -.00001f, uniform)
            assertEquals(.01f, crossed.scaleX)
            assertEquals(-.01f, crossed.scaleY)
        }
    }

    private fun TransformPose.at(i: Int) = map(corners[i])

    private fun TransformPose.begin(
        handle: Int, down: Offset, outside: Boolean = false, copy: Boolean = false,
    ) = PaintingTransformDrag(this, down, handle, outside, copy, 320, 200, 4f, null)

    private fun PaintingTransformDrag.drag(
        p: Offset = last, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false, locked: Boolean = false,
    ) = update(p, locked, false, ctrl, alt, shift)

    private fun near(expected: Offset, actual: Offset) {
        assertEquals(expected.x, actual.x, .001f)
        assertEquals(expected.y, actual.y, .001f)
    }

    @Test fun switchingModifiersAtRestAlwaysUsesTheOriginalGeometry() {
        val drag = pose.begin(0, bounds.topLeft)
        val target = Offset(25f, 24f)
        val free = drag.drag(target)
        near(target, free.at(0))
        near(bounds.bottomRight, free.at(2))
        val distorted = drag.drag(ctrl = true)
        near(target, distorted.at(0))
        for (i in 1..3) near(pose.at(i), distorted.at(i))
        val centered = drag.drag(ctrl = true, alt = true)
        near(Offset(95f, 96f), centered.at(2))
        near(bounds.center, centered.reference)
        val perspective = drag.drag(ctrl = true, alt = true, shift = true)
        assertEquals(TransformOperation.PERSPECTIVE, drag.operation)
        assertEquals(25f, perspective.at(0).x, .001f)
        assertEquals(95f, perspective.at(1).x, .001f)
        assertTrue(perspective.at(2).x > bounds.right)
        near(bounds.center, perspective.reference)
        repeat(25) {
            assertEquals(free, drag.drag())
            assertEquals(free, drag.drag(locked = true, shift = true))
            assertEquals(distorted, drag.drag(ctrl = true))
            assertEquals(perspective, drag.drag(ctrl = true, alt = true, shift = true))
        }
        assertEquals(pose, drag.drag(bounds.topLeft, ctrl = true))
    }

    @Test fun alternatePivotIsStableAcrossScalingRotationAndValueEntry() {
        val pivot = Offset(35f, 40f)
        val moved = pose.begin(TransformHandle.PIVOT, bounds.center).drag(pivot)
        for (i in 0..3) near(pose.at(i), moved.at(i))
        val scaled = moved.begin(2, bounds.bottomRight).drag(Offset(185f, 104f), alt = true, shift = true)
        near(pivot, scaled.reference)
        near(Offset(-15f, 0f), scaled.at(0))
        val exterior = moved.begin(TransformHandle.MOVE, pivot + Offset(200f, 0f), outside = true)
        val turned = exterior.drag(pivot + Offset(200f, 100f), shift = true)
        assertEquals(30f, turned.rotation)
        near(pivot, turned.reference)
        assertEquals(Offset(0f, 100f), exterior.drag().offset)
        for (field in TransformValue.entries.drop(2)) {
            val edited = turned.withValue(field, if (field == TransformValue.ROTATION) 380f else 33f, true)
            near(pivot, edited.reference)
            assertEquals(if (field == TransformValue.ROTATION) 20f else 33f, edited.value(field), .001f)
            assertEquals(edited, edited.withValue(field, Float.NaN, false))
        }
    }

    @Test fun skewKeepsTheOppositeEdgeInPlaceOnRotatedMirroredLayers() {
        val mirrored = pose.copy(scaleX = -1.25f, scaleY = .9f, rotation = 33f)
        for (i in 0..3) {
            val next = (i + 1) % 4
            val mid = (mirrored.at(i) + mirrored.at(next)) * .5f
            val delta = (mirrored.at(next) - mirrored.at(i)) * .2f
            val drag = mirrored.begin(4 + i, mid, copy = true)
            val result = drag.drag(mid + delta, ctrl = true, shift = i % 2 == 0)
            assertEquals(TransformOperation.SHEAR, drag.operation)
            for (j in 0..3) near(mirrored.at(j) + if (j == i || j == next) delta else Offset.Zero, result.at(j))
            near(mirrored.reference, drag.drag(ctrl = true, alt = true).reference)
        }
    }

    @Test fun copyAndInvalidShapesCannotStartAProjectiveEdit() {
        val drag = pose.begin(0, bounds.topLeft, copy = true)
        assertEquals(pose, drag.drag(Offset(28f, 32f), ctrl = true))
        assertEquals(TransformOperation.COPY_RESTRICTED, drag.operation)
        assertEquals(pose, drag.drag(ctrl = true, shift = true, alt = true))
        assertEquals(pose, pose.withCorners(listOf(Offset.Zero)))
        assertEquals(pose, pose.withCorners(pose.corners.reversed()))
        assertEquals(pose, pose.withCorners(List(4) { Offset.Zero }))
        assertEquals(pose, pose.begin(0, bounds.topLeft).drag(bounds.bottomRight, ctrl = true))
    }

    @Test fun numericEntryRespectsTheHostLimitsWithoutChangingReflections() {
        val reflected = pose.copy(scaleX = -1f, scaleY = .2f, scaleRange = .01f..16f)
        val enlarged = reflected.withValue(TransformValue.WIDTH, 8192f, true)
        assertEquals(-16f, enlarged.scaleX)
        assertEquals(3.2f, enlarged.scaleY, .001f)
        val reduced = reflected.withValue(TransformValue.HEIGHT, .001f, true)
        assertEquals(.01f, reduced.scaleY, .00001f)
        assertEquals(-.05f, reduced.scaleX, .0001f)
        val sheared = reflected.withValue(TransformValue.SHEAR_Y, -90f, false)
        assertEquals(-80f, sheared.value(TransformValue.SHEAR_Y), .0001f)
        assertTrue(abs(sheared.shape.shearY) < 6f)
        val vector = Offset(-6f, 5f)
        near(vector, sheared.inverseDelta(sheared.linear(vector)))
    }
}
