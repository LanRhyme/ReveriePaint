// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import com.reverie.paint.model.TypographyConfig
import org.json.JSONArray
import org.json.JSONObject

/** The project stores the layer index and name alongside the native id, which can change on reopen. */
fun textLayersJson(
    layers: Map<Long, List<TypographyConfig>>,
    locate: (Long) -> Pair<Int, String>,
): JSONArray = JSONArray().apply {
    for ((id, configs) in layers) {
        val (index, name) = locate(id)
        val items = JSONArray()
        for (config in configs) items.put(config.toJsonObject())
        put(
            JSONObject()
                .put("layerId", id)
                .put("layerIndex", index)
                .put("layerName", name)
                .put("items", items),
        )
    }
}

fun TypographyConfig.toJsonObject(): JSONObject {
    return JSONObject().apply {
        put("id", id)
        put("text", text)
        put("fontFamilyName", fontFamilyName)
        if (fontPath != null) put("fontPath", fontPath)
        put("fontSize", fontSize.toDouble())
        put("letterSpacingSp", letterSpacingSp.toDouble())
        put("lineHeightMultiplier", lineHeightMultiplier.toDouble())
        put("isBold", isBold)
        put("isItalic", isItalic)
        put("isUnderline", isUnderline)
        put("isAllCaps", isAllCaps)
        put("alignment", alignment)
        put("textColor", textColor)
        put("posX", posX.toDouble())
        put("posY", posY.toDouble())
        put("boxWidth", boxWidth.toDouble())
        put("boxHeight", boxHeight.toDouble())
        put("rotationDeg", rotationDeg.toDouble())
        put("snapEnabled", snapEnabled)
        put("isVertical", isVertical)
        put("verticalRtl", verticalRtl)
    }
}

fun typographyConfigFromJson(obj: JSONObject): TypographyConfig {
    val text = obj.optString("text", "")
    return TypographyConfig(
        id = obj.optString("id", java.util.UUID.randomUUID().toString()),
        text = text,
        fontFamilyName = obj.optString("fontFamilyName", "bundled:lxgw_wenkai"),
        fontPath = if (obj.has("fontPath")) obj.optString("fontPath") else null,
        fontSize = obj.optDouble("fontSize", 48.0).toFloat(),
        letterSpacingSp = obj.optDouble("letterSpacingSp", 0.0).toFloat(),
        lineHeightMultiplier = obj.optDouble("lineHeightMultiplier", 1.2).toFloat(),
        isBold = obj.optBoolean("isBold", false),
        isItalic = obj.optBoolean("isItalic", false),
        isUnderline = obj.optBoolean("isUnderline", false),
        isAllCaps = obj.optBoolean("isAllCaps", false),
        alignment = obj.optInt("alignment", 0),
        textColor = obj.optString("textColor", "#FFFFFF"),
        posX = obj.optDouble("posX", 100.0).toFloat(),
        posY = obj.optDouble("posY", 100.0).toFloat(),
        boxWidth = obj.optDouble("boxWidth", 400.0).toFloat(),
        boxHeight = obj.optDouble("boxHeight", 0.0).toFloat(),
        rotationDeg = obj.optDouble("rotationDeg", 0.0).toFloat(),
        snapEnabled = obj.optBoolean("snapEnabled", true),
        isVertical = obj.optBoolean("isVertical", false),
        verticalRtl = obj.optBoolean("verticalRtl", true),
    )
}

fun parseTextLayerJson(obj: JSONObject): Pair<Long, List<TypographyConfig>>? {
    val layerId = obj.optLong("layerId", 0L)
    if (layerId == 0L) return null

    if (obj.has("items")) {
        val arr = obj.optJSONArray("items") ?: return layerId to emptyList()
        val list = mutableListOf<TypographyConfig>()
        for (i in 0 until arr.length()) {
            val itemObj = arr.optJSONObject(i) ?: continue
            list.add(typographyConfigFromJson(itemObj))
        }
        return layerId to list
    } else if (obj.has("text")) {
        // 兼容单文本图层格式
        val cfg = typographyConfigFromJson(obj)
        return layerId to listOf(cfg)
    }
    return null
}
