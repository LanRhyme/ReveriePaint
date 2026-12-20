/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.reverie.paint.model

import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class CompStyle(val opacity: Int, val blend: String)

internal data class CompLayer(val visible: Boolean, val style: CompStyle? = null)

internal data class LayerComp(
    val name: String,
    val layers: Map<String, CompLayer>,
    val id: String = UUID.randomUUID().toString(),
) {
    val recordsStyle = layers.values.firstOrNull()?.style != null

    // Shared with ReverieCoreLayerComps. Keys are saved node UUIDs, never indices or display names.
    fun statesJson(): JSONObject = JSONObject().apply {
        for ((uuid, layer) in layers) {
            val style = layer.style
            if (style == null) put(uuid, layer.visible)
            else put(uuid, JSONArray().put(layer.visible).put(style.opacity).put(style.blend))
        }
    }

    fun fileName(): String = name.replace(Regex("""[\\/:*?"<>|\p{Cntrl}]"""), "_")
        .trim(' ', '.').ifEmpty { "comp" } + ".png"
}

internal data class LayerComps(
    val items: List<LayerComp> = emptyList(),
    val includeNew: Boolean = false,
) {
    // Auto-add replaces the immutable snapshot while a tap or a file picker may still hold
    // the previous one. A replacement or deletion, on the other hand, invalidates that request.
    fun current(comp: LayerComp): LayerComp? = items.firstOrNull { it.id == comp.id }

    fun nextName(format: (Int) -> String): String {
        val names = items.mapTo(hashSetOf()) { it.name }
        return (1..items.size + 1).firstNotNullOf { n -> format(n).takeUnless { it in names } }
    }

    fun capture(name: String, states: Map<String, CompLayer>, style: Boolean, replace: Int? = null): LayerComps {
        require(name.isNotBlank() && states.isNotEmpty())
        val comp = LayerComp(name.trim(), states.mapValues { (_, state) ->
            if (style) state else CompLayer(state.visible)
        })
        return copy(items = if (replace == null) items + comp else items.toMutableList().apply { set(replace, comp) })
    }

    // Preserve entries for deleted nodes. Undoing a deletion must recover the original state.
    fun addLayers(newLayers: Map<String, CompLayer>): LayerComps {
        if (!includeNew || items.isEmpty() || newLayers.isEmpty()) return this
        return copy(items = items.map { comp ->
            val additions = newLayers.filterKeys { it !in comp.layers }
            if (additions.isEmpty()) comp else comp.copy(layers = comp.layers + additions.mapValues { (_, layer) ->
                if (comp.recordsStyle) layer else CompLayer(layer.visible)
            })
        })
    }

    fun toJson(): JSONObject = JSONObject().put("include_new", includeNew).put("items", JSONArray().apply {
        for (comp in items) {
            put(JSONObject().put("id", comp.id).put("name", comp.name).put("layers", comp.statesJson()))
        }
    })

    companion object {
        fun fromJson(json: JSONObject?): LayerComps {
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
    }
}
