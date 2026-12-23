// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class CanvasBrushLimitsTest {
    @Test
    fun `liquify gesture and preference restore use the same canvas cap`() {
        assertEquals(1000f, CanvasBrushLimits.liquifySize(1600f, true, 1600f), 0f)
        assertEquals(200f, CanvasBrushLimits.liquifySize(1600f, true, 200f), 0f)
        assertEquals(1600f, CanvasBrushLimits.liquifySize(1600f, false, 200f), 0f)
        assertEquals(60f, CanvasBrushLimits.liquifySize(Float.NaN, false, 200f), 0f)
    }

    @Test
    fun `infinite automatic limit ignores initial frame dimensions`() {
        for (width in listOf(320, 800, 6400)) {
            assertEquals(1000.0, CanvasBrushLimits.maximum(width, 240, true, true, 1.0, 500.0), 0.0)
        }
    }

    @Test
    fun `manual limits can reduce but never raise the infinite cap`() {
        assertEquals(200.0, CanvasBrushLimits.maximum(320, 240, true, false, 1.0, 200.0), 0.0)
        assertEquals(1000.0, CanvasBrushLimits.maximum(320, 240, true, false, 1200.0, 2000.0), 0.0)
        assertEquals(999.9, CanvasBrushLimits.minimum(1200.0, true), 0.0)
    }

    @Test
    fun `fixed canvas keeps both existing size rules`() {
        assertEquals(2000.0, CanvasBrushLimits.maximum(1600, 4000, false, true, 1.0, 500.0), 0.0)
        assertEquals(1250.0, CanvasBrushLimits.maximum(4000, 1600, false, false, 1.0, 1250.0), 0.0)
    }

    @Test
    fun `temporary limit preserves original tool memory through reselect and document change`() {
        val memory = CanvasBrushSizeMemory()
        val effective = CanvasBrushLimits.presetSize(1600.0, true, true, 1.0, 500.0)
        memory.bind(1600.0, effective)
        assertEquals(1000.0, effective, 0.0)
        val snapshot = memory.requested(effective)
        assertEquals(1600.0, snapshot, 0.0)
        memory.bind(snapshot, effective)
        val restored = CanvasBrushLimits.presetSize(memory.requested(effective), false, true, 1.0, 500.0)
        assertEquals(1600.0, restored, 0.0)
    }

    @Test
    fun `new preset or explicit edit at the cap replaces the deferred size`() {
        val memory = CanvasBrushSizeMemory()
        memory.bind(1600.0, 1000.0)
        memory.bind(2400.0, 1000.0)
        assertEquals(2400.0, memory.requested(1000.0), 0.0)
        memory.clear()
        assertEquals(1000.0, memory.requested(1000.0), 0.0)
        memory.bind(1600.0, 1000.0)
        memory.bind(130.0, 130.0)
        assertEquals(130.0, memory.requested(130.0), 0.0)
    }

    @Test
    fun `temporary eraser uses its own preset maximum without replacing the drawing size`() {
        val memory = CanvasBrushSizeMemory()
        memory.bind(1600.0, 1000.0)
        val limit = CanvasBrushLimits.presetSize(1800.0, true, false, 1.0, 430.0)
        assertEquals(430.0, memory.limitTemporary("eraser", 1, 1800.0) { limit }, 0.0)
        assertEquals(30.0, memory.limitTemporary("eraser", 1, 30.0) { error("uncached") }, 0.0)
        assertEquals(220.0, memory.limitTemporary("eraser", 2, 1800.0) { 220.0 }, 0.0)
        assertEquals(520.0, memory.limitTemporary("another", 2, 1800.0) { 520.0 }, 0.0)
        assertEquals(1600.0, memory.requested(1000.0), 0.0)
    }
}
