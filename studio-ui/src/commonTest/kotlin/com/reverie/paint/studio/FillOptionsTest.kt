// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import com.reverie.paint.model.LayerSampling
import com.reverie.paint.studio.resources.*
import kotlin.test.*

class FillOptionsTest {
    @Test fun defaultsAndBoundsMatchTheBucketDrawer() {
        assertEquals(FillOptions(16, LayerSampling.ALL, 0, 0, 0, 1.0, "normal"), FillOptions())
        val invalid = FillOptions(-1, -1, Int.MAX_VALUE, 99, 84, Double.NaN, "bad")
        assertEquals(FillOptions(1, 1, 32, 32, 16), invalid.normalized())
        val low = FillOptions(111, 0, -99, -3, -5, -1.0, "diff")
        assertEquals(FillOptions(100, 0, -16, 0, 0, 0.0, "difference"), low.normalized())
        for (id in FillOptions.COMPOSITES) {
            val valid = FillOptions(composite = id)
            assertSame(valid, valid.normalized())
            assertEquals(id, LayerMode.fromId(id)?.menuId)
        }
    }

    @Test fun referenceSourceIsOptionalAndShortLabelsKeepTheSameIcons() {
        val ref = FillOptions(sampleLayers = LayerSampling.REFERENCE)
        assertSame(ref, ref.normalized())
        assertEquals(FillOptions(), ref.normalized(allowReference = false))
        assertEquals(Res.string.layer_reference, sampleLayerLabel(LayerSampling.REFERENCE))
        assertEquals(Res.string.fill_sample_reference_short, sampleLayerLabel(LayerSampling.REFERENCE, true))
        assertEquals(Res.drawable.ic_reference, sampleLayerIcon(LayerSampling.REFERENCE))
        assertEquals(Res.string.selection_current_layer, sampleLayerLabel(LayerSampling.CURRENT))
        assertEquals(Res.string.fill_sample_current_short, sampleLayerLabel(LayerSampling.CURRENT, true))
        assertEquals(Res.string.selection_all_layers, sampleLayerLabel(8))
        assertEquals(Res.drawable.ic_layers, sampleLayerIcon(-1))
    }
}
