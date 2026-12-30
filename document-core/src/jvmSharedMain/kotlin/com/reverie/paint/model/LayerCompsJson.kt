/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

// Shared with ReverieCoreLayerComps. Keys are saved node UUIDs, never indices or display names.
fun LayerComp.statesJson(): JSONObject = JSONObject().apply {
    for ((uuid, layer) in layers) {
        val style = layer.style
        if (style == null) put(uuid, layer.visible)
        else put(uuid, JSONArray().put(layer.visible).put(style.opacity).put(style.blend))
    }
}

fun LayerComps.toJson(): JSONObject = JSONObject().put("include_new", includeNew).put("items", JSONArray().apply {
    for (comp in items) {
        put(JSONObject().put("id", comp.id).put("name", comp.name).put("layers", comp.statesJson()))
    }
})

fun LayerComps.Companion.fromJson(json: JSONObject?): LayerComps {
    val entries = json?.optJSONArray("items") ?: return LayerComps()
    val ids = hashSetOf<String>()
    val items = (0 until entries.length()).mapNotNull { i ->
        // A damaged comp is skipped as a whole. Dropping just one entry would hide its layer.
        val comp = runCatching { parse(entries.getJSONObject(i)) }.getOrNull() ?: return@mapNotNull null
        if (ids.add(comp.id)) comp else comp.copy(id = UUID.randomUUID().toString())
    }
    return LayerComps(items, json.optBoolean("include_new"))
}

private fun parse(json: JSONObject): LayerComp {
    val name = (json.get("name") as String).trim()
    val states = json.getJSONObject("layers")
    require(name.isNotEmpty() && states.length() > 0)
    val layers = states.keys().asSequence().associateWith { id ->
        require(id.isNotBlank())
        when (val value = states.get(id)) {
            is Boolean -> CompLayer(value)
            is JSONArray -> {
                require(value.length() == 3 && value.get(0) is Boolean && value.get(1) is Int)
                val opacity = value.getInt(1)
                require(opacity in 0..255 && value.get(2) is String)
                CompLayer(value.getBoolean(0), CompStyle(opacity, value.getString(2)))
            }
            else -> error("Invalid layer state")
        }
    }
    val id = (json.opt("id") as? String)?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
    val comp = LayerComp(name, layers, id)
    require(layers.values.all { (it.style != null) == comp.recordsStyle })
    return comp
}
