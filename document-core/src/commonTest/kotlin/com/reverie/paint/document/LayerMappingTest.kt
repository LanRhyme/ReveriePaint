// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.document.LayerAdjustment.Curves
import com.reverie.paint.document.LayerAdjustment.GradientMap
import kotlin.test.*

class LayerMappingTest {
    @Test
    fun controlsAreBoundedAndTyped() {
        for (filter in listOf(Curves, GradientMap)) {
            val map = assertNotNull(LayerMapping.defaultFor(filter))
            val controls = map.controls()
            assertEquals(map, LayerMapping.decode(filter, controls))
            for (size in controls.indices) assertNull(LayerMapping.decode(filter, controls.copyOf(size)))
            assertNull(LayerMapping.decode(filter, controls + 0))
            assertNull(LayerMapping.decode(filter, controls.also { it[1] = Float.NaN.toBits() }))
            assertNull(LayerMapping.decode(filter, IntArray(LayerMapping.MAX_WORDS + 1)))
        }
        assertNull(LayerMapping.decode(Curves, intArrayOf(Int.MAX_VALUE)))
        val ramp = assertNotNull(LayerMapping.defaultFor(GradientMap)).controls()
        assertNull(LayerMapping.decode(GradientMap, ramp.also { it[3] = it[1] }))
        assertNull(LayerMapping.decode(LayerAdjustment.Invert, ramp))
    }

    @Test
    fun catalogCoversAndroidBuiltInsWithoutLocalIdCollisions() {
        assertEquals((0..35).toList(), LayerAdjustment.entries.map { it.id }.sorted())
        for (filter in LayerAdjustment.entries) {
            assertEquals(filter.needsMapping, LayerMapping.defaultFor(filter) != null)
        }
    }
}
