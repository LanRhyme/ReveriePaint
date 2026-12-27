// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.studio

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

class LayerLabelTest {
    @Test fun rowTintUsesLabelWhilePreservingSelectionAndDragFeedback() {
        val accent = Color.Magenta
        val label = layerLabelColor(3)
        assertEquals(label.copy(.12f), layerRowBackground(3, accent, selected = false))
        assertEquals(label.copy(.18f), layerRowBackground(3, accent, selected = false, multiSelected = true))
        assertEquals(label.copy(.26f), layerRowBackground(3, accent, selected = true))
        assertEquals(label.copy(.26f), layerRowBackground(3, accent, selected = false, insideGroup = true))
        assertEquals(Color.Transparent, layerRowBackground(3, accent, selected = true, dragging = true))
    }

    @Test fun missingOrInvalidLabelsFallBackToTheNormalSelectionHighlight() {
        for (label in listOf(-1, 0, 9)) {
            assertEquals(Color.Transparent, layerLabelColor(label))
            assertEquals(Color.Transparent, layerRowBackground(label, Color.Red, selected = false))
            assertEquals(Color.Red.copy(.22f), layerRowBackground(label, Color.Red, selected = true))
        }
    }
}
