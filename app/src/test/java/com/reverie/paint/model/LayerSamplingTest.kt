/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.model

import org.junit.Assert.assertEquals
import org.junit.Test

class LayerSamplingTest {
    @Test
    fun `marking auto selects fill and removing restores its last explicit source`() {
        val initial = LayerSampling(LayerSampling.CURRENT)
        val marked = initial.referenceChanged(available = true, autoSelect = true)
        assertEquals(LayerSampling.REFERENCE, marked.mode)
        assertEquals(LayerSampling.CURRENT, marked.base)
        assertEquals(initial, marked.referenceChanged(available = false, autoSelect = true))
        val manual = marked.select(LayerSampling.ALL, hasReference = true)
        assertEquals(LayerSampling.ALL, manual.mode)
        val replaced = manual.referenceChanged(available = true, autoSelect = true)
        assertEquals(LayerSampling.REFERENCE, replaced.mode)
        assertEquals(manual, replaced.referenceChanged(available = false))
    }

    @Test
    fun `picker and selection opt in and keep following a replacement`() {
        val initial = LayerSampling()
        assertEquals(initial, initial.referenceChanged(available = true))
        val ref = initial.select(LayerSampling.REFERENCE, hasReference = true)
        assertEquals(LayerSampling.REFERENCE, ref.referenceChanged(available = true).mode)
        assertEquals(initial, ref.referenceChanged(available = false))
    }

    @Test
    fun `cycle skips missing reference and rejects invalid sources`() {
        val current = LayerSampling(LayerSampling.CURRENT)
        assertEquals(current, current.select(LayerSampling.REFERENCE, hasReference = false))
        assertEquals(current, current.select(9, hasReference = true))
        assertEquals(LayerSampling.ALL, current.next(hasReference = false))
        assertEquals(LayerSampling.REFERENCE, current.next(hasReference = true))
        assertEquals(LayerSampling.ALL, current.copy(useReference = true).next(hasReference = true))
        assertEquals(LayerSampling.CURRENT, LayerSampling().next(hasReference = true))
    }
}
