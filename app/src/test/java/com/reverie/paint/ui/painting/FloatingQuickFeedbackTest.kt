// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.ui.painting

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingQuickFeedbackTest {
    private val host = IntSize(840, 1680)
    private val bubble = IntSize(408, 56)
    private val gap = 19

    private fun position(x: Int, y: Int, window: IntSize, vertical: Boolean = false): IntOffset {
        val origin = IntOffset(x, y)
        return origin + quickFeedbackOffset(host, origin, window, bubble, vertical, gap)
    }

    @Test fun `holding the grip at either edge keeps the whole label visible throughout collapse`() {
        var previousLeft = host.width
        var previousRight = 0
        for (width in 670 downTo 240) {
            val window = IntSize(width, 102)
            val left = position(18, 1200, window)
            val right = position(host.width - width - 18, 1200, window)
            assertTrue(left.x in gap..previousLeft)
            assertTrue(right.x in previousRight..(host.width - gap - bubble.width))
            assertEquals(1125, left.y)
            previousLeft = left.x
            previousRight = right.x
        }
        assertEquals(gap, previousLeft)
        assertEquals(host.width - gap - bubble.width, previousRight)
    }

    @Test fun `near the top the bubble goes below the controls without covering the grip`() {
        assertEquals(IntOffset(196, 133), position(280, 12, IntSize(240, 102)))
        assertEquals(IntOffset(196, 25), position(280, 100, IntSize(240, 102)))
    }

    @Test fun `the top toolbar leaves space for canvas zoom feedback unless there is no room below`() {
        val origin = IntOffset(18, 156)
        val short = IntSize(670, 102)
        val tall = IntSize(670, host.height - origin.y)
        val below = quickFeedbackOffset(host, origin, short, bubble, false, gap, preferBelowUntil = 214)
        val above = quickFeedbackOffset(host, origin, tall, bubble, false, gap, preferBelowUntil = 214)
        assertEquals(short.height + gap, below.y)
        assertEquals(-bubble.height - gap, above.y)
    }

    @Test fun `a vertical strip chooses the wider side and falls back above for a long name`() {
        val window = IntSize(114, 540)
        assertEquals(IntOffset(151, 642), position(18, 400, window, true))
        assertEquals(IntOffset(281, 642), position(708, 400, window, true))
        assertEquals(IntOffset(216, 325), position(363, 400, window, true))
    }

    @Test fun `partially outside and degenerate windows cannot invert the available range`() {
        for (x in listOf(-300, 0, 473, 840)) {
            for (y in listOf(-46, 0, 896, 1700)) {
                val target = position(x, y, IntSize(100, 100), true)
                assertTrue(target.x in gap..(host.width - gap - bubble.width))
                assertTrue(target.y in gap..(host.height - gap - bubble.height))
            }
        }
        val tiny = IntSize(24, 10)
        val centered = quickFeedbackOffset(tiny, IntOffset.Zero, tiny, IntSize(12, 8), false, gap)
        assertEquals(IntOffset(6, 1), centered)
        assertEquals(IntOffset.Zero, quickFeedbackOffset(IntSize.Zero, IntOffset.Zero, tiny, tiny, true, gap))
    }

    @Test fun `repeating an action refreshes its timeout and dismissal retains its exit content`() {
        val feedback = QuickFeedback()
        assertFalse(feedback.visible)
        feedback.show("Ink", 42)
        feedback.show("Ink", 42)
        assertTrue(feedback.visible)
        assertEquals(2L, feedback.revision)
        feedback.dismiss()
        assertFalse(feedback.visible)
        assertEquals("Ink", feedback.label)
        assertEquals(42, feedback.icon)
        feedback.show("Pencil", 15)
        assertTrue(feedback.visible)
        assertEquals("Pencil", feedback.label)
        assertEquals(15, feedback.icon)
    }
}
