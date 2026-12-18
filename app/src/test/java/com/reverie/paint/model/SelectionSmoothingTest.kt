/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class SelectionSmoothingTest {
    @Test
    fun `smooth radius preserves old settings and reaches the engine limit`() {
        assertEquals(0, (-1).coerceIn(SELECTION_SMOOTH_RANGE))
        for (radius in 0..32) assertEquals(radius, radius.coerceIn(SELECTION_SMOOTH_RANGE))
        assertEquals(32, 250.coerceIn(SELECTION_SMOOTH_RANGE))
    }

    @Test
    fun `smoothing removes isolated spikes and fills narrow notches without moving flat edges`() {
        // A scanline through a selection with a single-pixel gap and a stray pixel.
        var selected = (5..19).toSet() - 11 + 24
        fun grow(radius: Int) {
            selected = selected.flatMap { (it - radius)..(it + radius) }.toSet()
        }
        fun shrink(radius: Int) {
            selected = selected.filter { x -> ((x - radius)..(x + radius)).all { it in selected } }.toSet()
        }
        smoothSelectionEdges(2, open = { shrink(it); grow(it) }, grow = ::grow, shrink = ::shrink)
        assertEquals((5..19).toSet(), selected)
    }
}
