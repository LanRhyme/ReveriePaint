// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element

internal const val STORED_SELECTIONS = "storedSelections"
internal const val ORA_SELECTIONS = "reverie:stored-selections"

private const val REVP_HOST = "desktopHost"

/** Desktop REVP host rows are physical indices until masks and the reserved paper have been folded. */
internal fun JSONObject.readSelections(
    oraSources: List<LayerSource>? = null, desktopRevp: Boolean = false,
): List<RasterSelection> {
    if (!has(STORED_SELECTIONS)) return emptyList()
    val list = optJSONArray(STORED_SELECTIONS) ?: fail(ProjectIssue.DAMAGED)
    if (list.length() > MAX_STORED_SELECTIONS) fail(ProjectIssue.LIMIT)
    return List(list.length()) { index ->
        val item = list.optJSONObject(index) ?: fail(ProjectIssue.DAMAGED)
        val id = item.opt("id") as? String ?: fail(ProjectIssue.DAMAGED)
        val name = item.opt("name") as? String ?: fail(ProjectIssue.DAMAGED)
        val file = item.opt("file") as? String ?: fail(ProjectIssue.DAMAGED)
        val host = if (item.has("host")) {
            // Like clone-of, the reference follows the paint device even if a different ORA
            // editor has reordered the stack. Never attach to the old row number by accident.
            val sources = oraSources ?: fail(ProjectIssue.FEATURES)
            val path = item.opt("host") as? String ?: fail(ProjectIssue.DAMAGED)
            valid(path.isNotEmpty())
            sources.indices.singleOrNull { sources[it].path == path } ?: fail(ProjectIssue.DAMAGED)
        } else if (item.has(REVP_HOST)) {
            supported(desktopRevp)
            item.opt(REVP_HOST) as? Int ?: fail(ProjectIssue.DAMAGED)
        } else null
        supported(item.length() == (if (host == null) 3 else 4) && !file.endsWith(".tiles"))
        valid(file == selectionPath(index))
        RasterSelection(id, name, host)
    }
}

/** Android can save before its next history cleanup. Keep source paths stable across interleaved stashes. */
internal fun RasterProject.withoutTransformStashes(limits: RasterLimits): RasterProject {
    if (document.selections.none { isTransformStash(it.name) }) return this
    limits.validateSelections(document, androidImport = true)
    val saved = mutableListOf<RasterSelection>()
    val sources = document.selections.mapIndexed { index, selection ->
        val slot = if (isTransformStash(selection.name)) null else {
            saved.add(selection)
            saved.lastIndex
        }
        selectionSources[index].copy(slot = slot)
    }
    return copy(document = document.copy(selections = saved), editable = false, selectionSources = sources)
}

internal fun JSONObject.putSelections(selections: List<RasterSelection>, revpRows: IntArray? = null) {
    if (selections.isEmpty()) return
    put(STORED_SELECTIONS, JSONArray().apply {
        selections.forEachIndexed { index, selection ->
            put(JSONObject().apply {
                put("id", selection.id)
                put("name", selection.name)
                put("file", selectionPath(index))
                selection.hostIndex?.let { host ->
                    // An adjustment layer has no PNG in REVP. Every layer has a physical row.
                    if (revpRows != null) put(REVP_HOST, revpRows[host])
                    else put("host", RasterFormat.ORA.layerPath(host))
                }
            })
        }
    })
}

/** Like reverie:author, the ORA extension stores the same JSON as REVP, outside the layer tree. */
internal fun Element.readSelections(sources: List<LayerSource>): List<RasterSelection> {
    val local = ORA_SELECTIONS.substringAfter(':')
    if (!hasAttributeNS(EXTENSION, local)) {
        supported(!hasAttribute(ORA_SELECTIONS))
        return emptyList()
    }
    val json = parseProjectJson(getAttributeNS(EXTENSION, local))
    supported(json.length() == 1 && json.has(STORED_SELECTIONS))
    return json.readSelections(sources)
}

internal fun Element.putSelections(selections: List<RasterSelection>) {
    if (selections.isEmpty()) return
    val value = JSONObject().apply { putSelections(selections) }
    setAttributeNS(EXTENSION, ORA_SELECTIONS, value.toString())
}
