// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.core

import com.reverie.paint.core.brushstore.BrushApply
import com.reverie.paint.core.brushstore.ControlId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveBrushUpdatesTest {
    @Test
    fun `slider edits queue once and apply only the latest values before a stroke`() {
        val applied = mutableListOf<Pair<ControlId, Double>>()
        val queue = LiveBrushUpdates { id, value -> applied += id to value }
        val apply = queue.offer(ControlId.SIZE, 1.0)!!
        repeat(500) { assertNull(queue.offer(ControlId.SIZE, it + 2.0)) }
        assertNull(queue.offer(ControlId.OPACITY, 0.6))
        assertNull(queue.offer(ControlId.FLOW, 0.0))
        assertNull(queue.offer(ControlId.SIZE, Double.NaN))
        assertTrue(applied.isEmpty())
        queue.seal()
        apply()
        assertEquals(listOf(ControlId.SIZE to 501.0, ControlId.OPACITY to 0.6, ControlId.FLOW to 0.0), applied)
    }

    @Test
    fun `edits after a stroke or preset switch cannot modify a previously queued task`() {
        val values = mutableListOf<Double>()
        val queue = LiveBrushUpdates { _, value -> values += value }
        val before = queue.offer(ControlId.SIZE, 5.0)!!
        queue.seal()
        val after = queue.offer(ControlId.SIZE, 20.0)!!
        before()
        assertNull(queue.offer(ControlId.SIZE, 21.0))
        assertEquals(listOf(5.0), values)
        after()
        queue.offer(ControlId.SIZE, 22.0)!!()
        assertEquals(listOf(5.0, 21.0, 22.0), values)
    }

    @Test
    fun `edits arriving during a native call are delivered in a new slot`() {
        lateinit var queue: LiveBrushUpdates
        var next: (() -> Unit)? = null
        val values = mutableListOf<Double>()
        queue = LiveBrushUpdates { _, value ->
            values += value
            if (value == 1.0) next = queue.offer(ControlId.SIZE, 3.0)
        }
        queue.offer(ControlId.SIZE, 1.0)!!()
        assertEquals(listOf(1.0), values)
        next!!()
        assertEquals(listOf(1.0, 3.0), values)
    }

    @Test
    fun `slow preset completion preserves live slider edits and refines untouched fields`() {
        val start = BrushParams(size = 10.0)
        val current = start.copy(size = 32.0, flow = 0.4)
        val resolved = start.copy(size = 18.0, opacity = 0.3, paintOpId = "colorsmudge")
        assertEquals(resolved.copy(size = 32.0, flow = 0.4), BrushApply.mergeLiveBrushEdits(start, current, resolved))
        assertEquals(resolved, BrushApply.mergeLiveBrushEdits(start, start, resolved))
    }
}
