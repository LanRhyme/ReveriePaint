/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.*
import org.junit.Test

class QuickShapeDragTest {
    private val line = QuickShapeResult(QuickShapeType.LINE, listOf(Point2D(0f, 0f), Point2D(1000f, 0f)))
    private val capture = floatArrayOf(
        0f, 0f, 0.2f, 0.4f, 0f, 0f,
        500f, 0f, 1f, 0.4f, 0f, 0f,
        1000f, 0f, 0.2f, 0.4f, 0f, 0f,
    )

    @Test
    fun `measure rendered diameter and fall back on uniform backgrounds or clipped edges`() {
        val samples = QuickShapeReplay.samples(capture, line, false, line)
        val width = QuickShapeWidth.measure(samples, 24f, 23f) { _, y -> if (y in -8..7) 0 else -1 }
        assertEquals(16f, width, 0.1f)
        assertEquals(23f, QuickShapeWidth.measure(samples, 24f, 23f) { _, _ -> 0 }, 0f)
        assertEquals(23f, QuickShapeWidth.measure(samples, 24f, 23f) { _, _ -> null }, 0f)
    }

    @Test
    fun `translation reuses compact samples without accumulating drift`() {
        val drag = QuickShapeDrag()
        val start = drag.frame(capture, line, line, false, line).copyOf()
        assertTrue(start.size <= QuickShapeReplay.samples(capture, line, false, line).size / 6)
        for (n in 1..100) {
            val moved = QuickShapeGeometry.drag(line, -1, line.center, Point2D(n * 0.7f, -n.toFloat()))
            val sample = drag.frame(capture, line, moved, false, line)
            assertEquals(n * 0.7f + 1000, sample[sample.size - 6], 0.0001f)
            assertEquals(-n.toFloat(), sample[1], 0f)
        }
        assertArrayEquals(start, drag.frame(capture, line, line, false, line), 0f)
    }

    @Test
    fun `pressure peaks tilt and hard corners survive preview`() {
        val drag = QuickShapeDrag()
        val frame = drag.frame(capture, line, line, true, null)
        assertTrue((frame.indices step 6).any { frame[it] == 500f && frame[it + 2] == 1f })
        assertTrue((frame.indices step 6).all { frame[it + 3] == 0.4f })
        val box = QuickShapeResult(QuickShapeType.RECTANGLE, emptyList(), Point2D(0f, 0f), 100f, 80f)
        val loop = drag.frame(capture, box, box, false, null)
        for (corner in QuickShapeGeometry.corners(box)) {
            assertTrue((loop.indices step 6).any { loop[it] == corner.x && loop[it + 1] == corner.y })
        }
    }
}
