/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import kotlin.test.*
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.hypot

class QuickShapeMorphTest {
    @Test
    fun `a loop drawn from any seam and in either direction does not collapse mid transition`() {
        val circle = QuickShapeResult(QuickShapeType.CIRCLE, emptyList(), Point2D(0f, 0f), 100f, 100f)
        for (direction in listOf(1, -1)) {
            val capture = FloatArray(97 * 6)
            for (i in 0..96) {
                val t = 1.87 + direction * i * PI / 48
                capture[i * 6] = (100 * cos(t)).toFloat()
                capture[i * 6 + 1] = (100 * sin(t)).toFloat()
            }
            val frame = QuickShapeMorph(capture, circle, null, circle, true).frame(0.5f)
            assertTrue(frame.isNotEmpty())
            for (i in frame.indices step 6) {
                val x = frame[i]
                val y = frame[i + 1]
                assertEquals(100f, hypot(x, y), 0.1f)
            }
        }
    }

    @Test
    fun `open line keeps both endpoints and a later change starts at the previous shape`() {
        val points = listOf(Point2D(0f, 0f), Point2D(40f, 0f))
        val shape = QuickShapeResult(QuickShapeType.LINE, points)
        val original = FloatArray(18).apply { this[6] = 20f; this[7] = 4f; this[12] = 40f }
        val morph = QuickShapeMorph(original, shape, null, shape, true)
        val start = morph.frame(0f)
        val middle = start.size / 12 * 6
        assertEquals(4f, start[middle + 1], 0.001f)
        assertEquals(2f, morph.frame(0.5f)[middle + 1], 0.001f)
        assertEquals(0f, morph.frame(1f)[middle + 1], 0.001f)
        val changed = shape.copy(points = listOf(points.first(), Point2D(0f, 30f)))
        val next = QuickShapeMorph(original, shape, shape, changed, true)
        assertEquals(40f, next.frame(0f)[next.frame(0f).size - 6], 0.001f)
        assertEquals(30f, next.frame(1f)[next.frame(1f).size - 5], 0.001f)
        assertTrue(QuickShapeMorph(floatArrayOf(), shape, null, shape, true).frame(0.5f).isEmpty())
    }

    @Test
    fun `pressure and tilt transition continuously to the exact replay for both pressure modes`() {
        val line = QuickShapeResult(QuickShapeType.LINE, listOf(Point2D(0f, 0f), Point2D(40f, 0f)))
        val original = floatArrayOf(
            0f, 0f, 0.1f, 0.2f, 0f, 0f,
            20f, 2f, 1f, 0.8f, 0f, 0f,
            40f, 0f, 0.1f, 0.2f, 0f, 0f,
        )
        for (pressure in listOf(false, true)) {
            val morph = QuickShapeMorph(original, line, null, line, pressure)
            val end = QuickShapeReplay.samples(original, line, pressure, line)
            val center = end.size / 12 * 6
            assertContentEquals(end, morph.frame(1f))
            assertEquals(1f, morph.frame(0f)[center + 2], 0.001f)
            assertEquals(if (pressure) 1f else 0.7f, morph.frame(0.5f)[center + 2], 0.001f)
            assertEquals(0.8f, end[center + 3], 0.001f)
            assertEquals(0.8f, morph.frame(0.5f)[center + 3], 0.001f)
            assertSame(morph.frame(0.3f), morph.frame(0.7f))
        }
    }

    @Test
    fun `intermediate frames cannot be committed as finished shapes`() {
        val session = QuickShapeSession()
        session.begin()
        session.preview(-1)
        session.replayFinished(true, -1)
        assertEquals(QuickShapeAction.CancelPreviewCommitStash, session.cancel())
        assertEquals(QuickShapeAction.ReplayThenEnd, session.commit(1))
        session.replayFinished(true, 1)
        assertEquals(QuickShapeAction.EndPreview, session.commit(1))
        assertEquals(QuickShapeAction.ReplayThenEnd, session.commit(2))
    }
}
