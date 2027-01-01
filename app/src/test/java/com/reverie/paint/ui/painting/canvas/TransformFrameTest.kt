/* SPDX-License-Identifier: GPL-3.0-or-later */

package com.reverie.paint.ui.painting.canvas

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.reverie.paint.core.TransformState
import com.reverie.paint.studio.TransformHandle
import com.reverie.paint.core.tfHandles
import com.reverie.paint.model.TransformMode
import com.reverie.paint.studio.PaintingTransformFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TransformFrameTest {
    private fun frame(bounds: Rect, active: Int = -1) = PaintingTransformFrame(
        listOf(bounds.topLeft, bounds.topRight, bounds.bottomRight, bounds.bottomLeft),
        1f, 400f, 400f, active,
    )

    @Test
    fun `empty space inside and outside moves including the stem between frame and knob`() {
        val box = frame(Rect(100f, 100f, 300f, 300f))
        for (point in listOf(box.center, Offset(200f, 85f), Offset(20f, 20f), Offset(315f, 200f))) {
            assertEquals(PaintingTransformFrame.MOVE, box.hit(point))
        }
        assertEquals(Offset(200f, 62f), box.rotationCenter)
        assertTrue(box.hit(box.rotationCenter) in PaintingTransformFrame.rotationHandles)
    }

    @Test
    fun `small and thin selections leave room to move beside and between the edges`() {
        for (width in listOf(4f, 16f, 200f)) {
            val box = frame(Rect(100f, 100f, 100f + width, 104f))
            assertEquals(PaintingTransformFrame.MOVE, box.hit(box.center))
            assertEquals(PaintingTransformFrame.MOVE, box.hit(box.center - Offset(0f, 5f)))
            assertEquals(4, box.hit(box.center - Offset(0f, 2f)))
            assertEquals(6, box.hit(box.center + Offset(0f, 2f)))
            assertEquals(0, box.hit(box.corners[0]))
            assertEquals(box.rotationHandle, box.hit(box.rotationCenter))
        }
        val flat = frame(Rect(100f, 100f, 100f, 110f))
        assertEquals(PaintingTransformFrame.MOVE, flat.hit(flat.center))
    }

    @Test
    fun `all corners and edges keep their scale axes after rotation translation and reflection`() {
        for (mode in listOf(TransformMode.STANDARD, TransformMode.FREE)) {
            val state = TransformState()
            state.reset(Rect(100f, 100f, 200f, 200f))
            state.mode = mode
            state.tx = 90f
            state.ty = 70f
            state.rotation = 37f
            state.scaleX = -1.5f
            val points = tfHandles(state)
            val box = PaintingTransformFrame(points, 2f, 500f, 500f)
            for (i in 0..3) {
                assertEquals(i, box.hit(points[i]))
                assertEquals(i + 4, box.hit((points[i] + points[(i + 1) % 4]) * 0.5f))
            }
            assertEquals(76f, (box.rotationCenter - box.rotationAnchor).getDistance(), 0.001f)
            assertEquals(box.rotationHandle, box.hit(box.rotationCenter))
            assertEquals(PaintingTransformFrame.MOVE, box.hit(box.center))
        }
    }

    @Test
    fun `draggable reference and outside test work in skewed mirrored screen space`() {
        val points = listOf(Offset(280f, 80f), Offset(120f, 65f), Offset(80f, 230f), Offset(300f, 260f))
        val pivot = Offset(180f, 101f)
        val box = PaintingTransformFrame(points, 1f, 400f, 400f, reference = pivot)
        assertEquals(TransformHandle.PIVOT, box.hit(pivot))
        assertEquals(PaintingTransformFrame.MOVE, box.hit(box.center))
        assertTrue(box.contains(pivot))
        assertTrue(!box.contains(Offset(92f, 80f)))
        for (i in 0..3) assertEquals(i + 4, box.hit(box.midpoint(i)))
    }

    @Test
    fun `rotation picks a visible edge and stays attached to it throughout the drag`() {
        val topClipped = frame(Rect(100f, 5f, 300f, 205f))
        assertEquals(Offset(200f, 243f), topClipped.rotationCenter)
        val active = topClipped.hit(topClipped.rotationCenter)
        val locked = frame(Rect(100f, 100f, 300f, 300f), active)
        assertEquals(Offset(200f, 338f), locked.rotationCenter)
        val full = frame(Rect(0f, 0f, 400f, 400f))
        assertEquals(Offset(200f, 38f), full.rotationCenter)
        assertTrue(full.hit(full.rotationCenter) in PaintingTransformFrame.rotationHandles)
        assertEquals(PaintingTransformFrame.MOVE, full.hit(full.center))
    }
}
