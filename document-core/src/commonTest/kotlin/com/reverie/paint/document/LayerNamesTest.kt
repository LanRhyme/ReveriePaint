// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import kotlin.test.Test
import kotlin.test.assertEquals

class LayerNamesTest {
    @Test
    fun paintCountsOnlyDefaultNamesAcrossLanguages() {
        val names = listOf("Background", "Group 23", "颜料图层3", " paint layer 6 ", "Layer 5", "Layer 7 copy")
        assertEquals(7, nextLayerNumber(names, "Layer"))
        assertEquals(1, nextLayerNumber(emptyList(), "Layer"))
        assertEquals(2, nextLayerNumber(listOf("Layer 1", "Layer 2147483647"), "Layer"))
    }

    @Test
    fun unnumberedFirstGroupAndEscapedLocalizedPrefix() {
        fun group(vararg names: String) = nextLayerNumber(names.toList(), "G.", DefaultLayerName.Group)
        assertEquals(0, group("Ga 2"))
        assertEquals(1, group("图层组"))
        assertEquals(4, group("G. 2", "Group 3"))
    }
}
