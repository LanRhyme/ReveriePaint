// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.TypographyConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.json.JSONArray
import org.json.JSONObject

class TypographyJsonTest {
    @Test
    fun projectArrayPreservesItemOrderStylesAndEscapesLayerNames() {
        val first = TypographyConfig(
            text = "上\n下 \"🌙\"",
            fontFamilyName = "custom_ink",
            fontPath = "C:\\fonts\\墨.ttf",
            fontSize = 66.5f,
            letterSpacingSp = -1.25f,
            lineHeightMultiplier = 1.75f,
            isBold = true,
            isItalic = true,
            isUnderline = true,
            isAllCaps = true,
            alignment = 2,
            textColor = "#26A387",
            posX = -2.75f,
            posY = 20.5f,
            boxWidth = 234f,
            boxHeight = 123f,
            rotationDeg = -22.5f,
            snapEnabled = false,
            isVertical = true,
            verticalRtl = false,
        )
        val second = TypographyConfig(text = "A")
        val layerId = 4_294_967_297L
        val layers = linkedMapOf(layerId to listOf(first, second), 3L to listOf(TypographyConfig(text = "B")))
        val name = "图层 \"一\"\n二"
        val saved = textLayersJson(layers) { if (it == layerId) 4 to name else 1 to "B" }
        val restored = JSONArray(saved.toString())
        assertEquals(2, restored.length())
        val layer = restored.getJSONObject(0)
        assertEquals(4, layer.getInt("layerIndex"))
        assertEquals(name, layer.getString("layerName"))
        assertFalse(layer.getJSONArray("items").getJSONObject(1).has("fontPath"))
        assertEquals(layerId to layers.getValue(layerId), parseTextLayerJson(layer))
        assertEquals(3L to layers.getValue(3L), parseTextLayerJson(restored.getJSONObject(1)))
    }

    @Test
    fun legacyLayerWithoutItemIdsUsesCurrentDefaultStyle() {
        val legacy = JSONObject().put("layerId", 41L).put("text", "单行")
        val (id, items) = assertNotNull(parseTextLayerJson(legacy))
        assertEquals(41L, id)
        assertEquals(TypographyConfig(id = items.single().id, text = "单行"), items.single())
    }

    @Test
    fun missingLayerAndMissingContentAreIgnoredAndEmptyProjectsStayEmpty() {
        assertNull(parseTextLayerJson(JSONObject().put("text", "Missing layer")))
        assertNull(parseTextLayerJson(JSONObject().put("layerId", 4L)))
        assertEquals("[]", textLayersJson(emptyMap()) { error("No layers to resolve") }.toString())
    }

    @Test
    fun invalidArrayElementsAreSkippedWithoutLosingTheNextItem() {
        val valid = TypographyConfig(text = "kept")
        val items = JSONArray().put("ignored").put(valid.toJsonObject())
        val layer = JSONObject().put("layerId", 4L).put("items", items)
        assertEquals(4L to listOf(valid), parseTextLayerJson(layer))
        assertEquals(4L to emptyList<TypographyConfig>(), parseTextLayerJson(layer.put("items", 9)))
    }
}
