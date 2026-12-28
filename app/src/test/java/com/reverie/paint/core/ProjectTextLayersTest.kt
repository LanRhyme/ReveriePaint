/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.reverie.paint.core

import com.reverie.paint.document.textLayersJson
import com.reverie.paint.model.LayerNodeType
import com.reverie.paint.model.TypographyConfig
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectTextLayersTest {
    private fun layer(i: Int, name: String = "Text", type: Int = LayerNodeType.PAINT) = PaintViewModel.LayerUiState(
        index = i, id = 100L + i, name = name, visible = true, locked = false, alphaLocked = false,
        isGroup = type == LayerNodeType.GROUP, nodeType = type, depth = 0, colorLabel = 0,
        clipped = false, isBackground = i == 0, soloed = false, opacity = 1.0, blendMode = "normal",
    )

    private val layers = listOf(layer(0), layer(1), layer(2), layer(3, "Label"))
    private val first = listOf(TypographyConfig(text = "a"))
    private val second = listOf(TypographyConfig(text = "b"), TypographyConfig(text = "c", isVertical = true))

    @Test fun indexedTextUsesTheSamePhysicalSlotEvenWhenIdsChangeAndTheRecordOrderIsReversed() {
        val json = textLayersJson(linkedMapOf(2L to second, 1L to first)) { it.toInt() to "Text" }
        val records = readTextLayers(JSONArray(json.toString()))
        assertEquals(mapOf(102L to second, 101L to first), restoreTextLayers(records, layers))
        assertEquals(mapOf(102L to second), restoreTextLayers(records.take(1), layers))
    }

    @Test fun earlierLegacyItemCannotTakeTheIndexedTarget() {
        val legacy = JSONObject().put("layerId", 101L).put("layerName", "Text").put("text", "old")
        val json = JSONArray().put(legacy).put(textLayersJson(mapOf(1L to first)) { 1 to "Text" }.getJSONObject(0))
        val result = restoreTextLayers(readTextLayers(json), layers)
        assertEquals(first, result[101L])
        assertEquals("old", result.getValue(102L).single().text)
    }

    @Test fun changedStackOnlyFallsBackToAnUnambiguousNameForModernRecords() {
        val record = SavedTextLayer(101, 9, "Label", second)
        assertEquals(mapOf(103L to second), restoreTextLayers(listOf(record), layers))
        for (name in listOf("Text", "Missing")) {
            assertTrue(restoreTextLayers(listOf(record.copy(name = name)), layers).isEmpty())
        }
    }

    @Test fun reservedAndNonPaintNodesStayUntouchedEvenIfTheirNamesMatch() {
        val stack = layers + layer(4, type = LayerNodeType.GROUP) + layer(5, type = LayerNodeType.TRANSPARENCY_MASK)
        val records = listOf(0, 1, 4, 5).map { SavedTextLayer(100L + it, it, "Text", first) }
        assertTrue(restoreTextLayers(records, stack, setOf(101L)).isEmpty())
    }

    @Test fun oldSingleItemFallbackAndMissingMetadataRemainReadable() {
        val record = SavedTextLayer(0x1234, -1, "", first)
        assertEquals(mapOf(102L to first), restoreTextLayers(listOf(record.copy(oldId = 102)), layers))
        assertEquals(mapOf(101L to first), restoreTextLayers(listOf(record), layers))
        assertTrue(readTextLayers(null).isEmpty())
        assertTrue(readTextLayers(JSONArray().put(1).put(JSONObject().put("layerId", 1))).isEmpty())
    }
}
