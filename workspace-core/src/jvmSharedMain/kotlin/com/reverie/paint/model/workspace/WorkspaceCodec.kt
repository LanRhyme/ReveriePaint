// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.model.workspace

import org.json.JSONArray
import org.json.JSONObject

/** Versioned, bounded preferences. Never persist Compose state, pixels, or document data. */
object WorkspaceCodec {
    const val LIMIT = 16 * 1024

    fun encode(workspace: Workspace): String = JSONObject().apply {
        put("version", 1)
        put("locked", workspace.locked)
        put("main", encodeNode(workspace.main))
        put("windows", JSONArray().apply {
            workspace.windows.forEach { window ->
                put(encodeBounds(window.bounds).put("root", encodeNode(window.root)))
            }
        })
        if (workspace.hidden.isNotEmpty()) put("hidden", JSONArray().apply {
            workspace.hidden.forEach { slot ->
                put(JSONObject().apply {
                    put("leaf", encodeNode(slot.leaf))
                    put("neighbours", JSONArray(slot.neighbours.map { it.name }))
                    put("side", slot.side.name)
                    put("ratio", slot.ratio.toDouble())
                    put("index", slot.index)
                    if (slot.autoSize) put("auto", true)
                    slot.bounds?.let { put("bounds", encodeBounds(it)) }
                })
            }
        })
    }.toString()

    private fun encodeBounds(rect: DockRect) = JSONObject()
        .put("x", rect.x.toDouble()).put("y", rect.y.toDouble())
        .put("w", rect.w.toDouble()).put("h", rect.h.toDouble())

    private fun readBounds(obj: JSONObject): DockRect {
        fun read(key: String) = obj.getDouble(key).toFloat().also { require(it in 0f..32768f) }
        return DockRect(read("x"), read("y"), read("w"), read("h"))
    }

    private fun readSlot(obj: JSONObject): DockSlot {
        val neighbours = obj.getJSONArray("neighbours")
        require(neighbours.length() < DockItem.entries.size)
        return DockSlot(
            leaf = readNode(obj.getJSONObject("leaf")),
            bounds = if (obj.has("bounds")) readBounds(obj.getJSONObject("bounds")) else null,
            neighbours = List(neighbours.length()) { DockItem.valueOf(neighbours.getString(it)) },
            side = Side.valueOf(obj.getString("side")),
            ratio = obj.getDouble("ratio").toFloat(),
            index = obj.getInt("index"),
            autoSize = obj.optBoolean("auto"),
        )
    }

    private fun encodeNode(node: DockNode): JSONObject = JSONObject().apply {
        when (node) {
            EmptyDock -> put("empty", true)
            is Rail -> put("rail", node.item.name).put("vertical", node.vertical).put("lanes", node.lanes)
            is Tabs -> put("tabs", JSONArray(node.items.map { it.name })).put("active", node.active.name)
            is Split -> put("across", node.across).put("ratio", node.ratio.toDouble())
                .put("first", encodeNode(node.first)).put("second", encodeNode(node.second))
                .put("auto", node.autoSize)
        }
    }

    private fun readNode(obj: JSONObject, depth: Int = 0): DockNode {
        require(depth <= DockItem.entries.size)
        return when {
            obj.optBoolean("empty") -> EmptyDock
            obj.has("rail") -> Rail(
                DockItem.valueOf(obj.getString("rail")), obj.getBoolean("vertical"), obj.optInt("lanes", 1),
            )
            obj.has("tabs") -> {
                val tabs = obj.getJSONArray("tabs")
                require(tabs.length() in 1..DockItem.entries.size)
                val items = List(tabs.length()) { DockItem.valueOf(tabs.getString(it)) }
                Tabs(items, DockItem.valueOf(obj.getString("active")))
            }
            else -> {
                val first = readNode(obj.getJSONObject("first"), depth + 1)
                val second = readNode(obj.getJSONObject("second"), depth + 1)
                Split(
                    obj.getBoolean("across"), first, second, obj.getDouble("ratio").toFloat(),
                    obj.optBoolean("auto", first is Rail || second is Rail),
                )
            }
        }
    }

    fun decode(json: String?): Workspace? {
        if (json.isNullOrBlank() || json.length > LIMIT) return null
        // Reject pathological nesting before passing arbitrary imported text to Android's recursive parser.
        var depth = 0
        for (c in json) {
            if (c == '{' || c == '[') depth++
            if (c == '}' || c == ']') depth--
            if (depth !in 0..20) return null
        }
        if (depth != 0) return null
        return try {
            val doc = JSONObject(json)
            require(doc.getInt("version") == 1)
            val windows = doc.getJSONArray("windows")
            val hidden = if (doc.has("hidden")) doc.getJSONArray("hidden") else JSONArray()
            require(windows.length() + hidden.length() <= DockItem.entries.size)
            Workspace(
                main = readNode(doc.getJSONObject("main")),
                windows = List(windows.length()) {
                    val win = windows.getJSONObject(it)
                    DockWindow(readNode(win.getJSONObject("root")), readBounds(win))
                },
                locked = doc.getBoolean("locked"),
                hidden = List(hidden.length()) { readSlot(hidden.getJSONObject(it)) },
            )
        } catch (_: Exception) {
            null
        }
    }
}
