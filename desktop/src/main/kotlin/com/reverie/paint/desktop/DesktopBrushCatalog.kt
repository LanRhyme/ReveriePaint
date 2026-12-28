// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.desktop

import com.reverie.paint.model.BrushCatalog
import com.reverie.paint.model.BrushCopy
import com.reverie.paint.model.BrushInputProfile
import com.reverie.paint.model.BrushSizeLimits
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Store the catalog in the same atomic file as the independent overrides on its copies. */
internal const val BRUSH_CATALOG = "@catalog"

private val folderKey = Regex("folder_[0-9a-f]{16}")
private val copyKey = Regex("brush_[0-9a-f]{16}\\.kpp")
private const val MAX_ENTRIES = 4096

internal fun BrushSizeLimits.toSizeJson(): JSONArray = JSONArray().put(minimum).put(maximum)

internal fun JSONArray.brushSizeLimits() = BrushSizeLimits(getDouble(0), getDouble(1))

internal fun BrushCatalog.toCatalogJson(): String {
    val folderRows = JSONArray().also { result ->
        folders.forEach { (key, label) -> result.put(JSONArray().put(key).put(label)) }
    }
    val copyRows = JSONArray().also { result ->
        copies.forEach { (key, item) ->
            val row = JSONArray().put(key).put(item.name).put(item.source)
            if (item.input != null || item.credits != null) {
                row.put(item.input?.toBrushJson() ?: JSONObject.NULL)
                row.put(item.credits?.toBrushJson() ?: JSONObject.NULL)
            }
            result.put(row)
        }
    }
    return JSONObject().put("folders", folderRows).put("copies", copyRows)
        .put("assignments", JSONObject(assignments))
        .put("icons", JSONObject(icons))
        .put("size_limits", JSONObject(sizeLimits.mapValues { it.value.toSizeJson() }))
        .apply {
            if (slotOverrides.isNotEmpty()) {
                val rows = JSONObject()
                for ((id, slots) in slotOverrides) {
                    val profile = BrushInputProfile(useLocalSlots = slots.local, banks = slots.banks)
                    rows.put(id, JSONObject(profile.encode()))
                }
                put("slider_slots", rows)
            }
        }
        .put("folder_order", JSONArray(folderOrder)).put("order", JSONArray(order)).toString()
}

private fun resourceName(id: String) = id.length in 5..1024 &&
    id.none { it.isISOControl() || it == '/' || it == '\\' } &&
    (id.endsWith(".kpp") || id.endsWith(".myb"))

internal fun readBrushCatalog(text: String): BrushCatalog? = try {
    val data = JSONObject(text)
    val folders = buildMap {
        val items = data.getJSONArray("folders")
        require(items.length() <= BrushCatalog.MAX_FOLDERS)
        repeat(items.length()) { index ->
            val item = items.getJSONArray(index)
            val id = item.getString(0)
            val label = item.getString(1)
            require(folderKey.matches(id) && BrushCatalog.validName(label))
            require(put(id, label) == null)
        }
    }
    val copies = buildMap {
        val items = data.getJSONArray("copies")
        require(items.length() <= BrushCatalog.MAX_COPIES)
        repeat(items.length()) { index ->
            val item = items.getJSONArray(index)
            val id = item.getString(0)
            val label = item.getString(1)
            val source = item.getString(2)
            require(copyKey.matches(id) && BrushCatalog.validName(label))
            require(resourceName(source) && !copyKey.matches(source))
            val input = if (item.isNull(3)) null else readBrushInput(item.getJSONObject(3))
            val credits = if (item.isNull(4)) null else readBrushCredits(item.getJSONObject(4))
            require(put(id, BrushCopy(label, source, input, credits)) == null)
        }
    }
    val catalog = BrushCatalog(folders, copies)
    fun preset(id: String) = resourceName(id) && (!copyKey.matches(id) || id in copies)
    fun order(key: String, valid: (String) -> Boolean): List<String> {
        val items = data.getJSONArray(key)
        require(items.length() <= MAX_ENTRIES)
        return List(items.length()) { items.getString(it).also { id -> require(valid(id)) } }.distinct()
    }
    val groups = data.getJSONObject("assignments")
    require(groups.length() <= MAX_ENTRIES)
    val assignments = groups.keySet().associateWith { id ->
        groups.getString(id).also { require(preset(id) && catalog.supportsGroup(it)) }
    }
    fun <T> overrides(key: String, decode: JSONObject.(String) -> T): Map<String, T> {
        if (!data.has(key)) return emptyMap()
        val entries = data.getJSONObject(key)
        require(entries.length() <= MAX_ENTRIES)
        return entries.keySet().associateWith { id ->
            require(preset(id))
            entries.decode(id)
        }
    }
    catalog.copy(
        icons = overrides("icons") { id -> getString(id).also { require(BrushCatalog.validIcon(it)) } },
        sizeLimits = overrides("size_limits") { id -> getJSONArray(id).brushSizeLimits() },
        slotOverrides = overrides("slider_slots") { id ->
            BrushInputProfile.decode(getJSONObject(id).toString()).sliderSlots
        },
        assignments = assignments,
        order = order("order", ::preset),
        folderOrder = order("folder_order", catalog::supportsGroup),
    )
} catch (_: JSONException) {
    null
} catch (_: IllegalArgumentException) {
    null
}
