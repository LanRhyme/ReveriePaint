// SPDX-License-Identifier: GPL-3.0-or-later
package com.reverie.paint.document

import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element

internal const val STORED_SELECTIONS = "storedSelections"
internal const val ORA_SELECTIONS = "reverie:stored-selections"
internal const val ORA_SELECTION_HOST = "reverie:selection-host"
private const val ORA_GROUP_HOST = "groupHost"
private const val REVP_HOST = "desktopHost"

/** Desktop REVP host rows are physical indices until masks and the reserved paper have been folded. */
internal fun JSONObject.readSelections(
    oraSources: List<LayerSource>? = null, desktopRevp: Boolean = false,
    oraGroupHosts: Map<String, Int> = emptyMap(), paths: RevpPaths = RevpPaths.Png,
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
        } else if (item.has(ORA_GROUP_HOST)) {
            supported(oraSources != null)
            val key = item.opt(ORA_GROUP_HOST) as? String ?: fail(ProjectIssue.DAMAGED)
            oraGroupHosts[key] ?: fail(ProjectIssue.DAMAGED)
        } else if (item.has(REVP_HOST)) {
            supported(desktopRevp)
            item.opt(REVP_HOST) as? Int ?: fail(ProjectIssue.DAMAGED)
        } else null
        supported(item.length() == (if (host == null) 3 else 4))
        supported(paths == RevpPaths.Tiles || !file.endsWith(".tiles"))
        valid(file == paths.selection(index))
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

internal fun JSONObject.putSelections(
    selections: List<RasterSelection>, revpRows: IntArray? = null, oraGroups: Map<Int, String> = emptyMap(),
    paths: RevpPaths = RevpPaths.Png,
) {
    if (selections.isEmpty()) return
    put(STORED_SELECTIONS, JSONArray().apply {
        selections.forEachIndexed { index, selection ->
            put(JSONObject().apply {
                put("id", selection.id)
                put("name", selection.name)
                put("file", paths.selection(index))
                selection.hostIndex?.let { host ->
                    // An adjustment layer has no PNG in REVP. Every layer has a physical row.
                    when {
                        revpRows != null -> put(REVP_HOST, revpRows[host])
                        host in oraGroups -> put(ORA_GROUP_HOST, oraGroups.getValue(host).substringBefore(' '))
                        else -> put("host", RasterFormat.ORA.layerPath(host))
                    }
                }
            })
        }
    })
}

/**
 * A stack has no PNG of its own. Its first selection path identifies the stack across moves.
 * Keep all paths on the stack to detect a lost or misdirected second attachment as well.
 */
internal fun List<RasterSelection>.oraGroupSelections(isGroup: (Int) -> Boolean): Map<Int, String> {
    val paths = mutableMapOf<Int, MutableList<String>>()
    forEachIndexed { index, item ->
        val host = item.hostIndex ?: return@forEachIndexed
        if (isGroup(host)) paths.getOrPut(host) { mutableListOf() }.add(selectionPath(index))
    }
    return paths.mapValues { it.value.joinToString(" ") }
}

/** Like reverie:author, the ORA extension stores the same JSON as REVP, outside the layer tree. */
internal fun Element.readSelections(sources: List<LayerSource>, groups: Map<Int, String>): List<RasterSelection> {
    val local = ORA_SELECTIONS.substringAfter(':')
    if (!hasAttributeNS(EXTENSION, local)) {
        supported(!hasAttribute(ORA_SELECTIONS))
        valid(groups.isEmpty())
        return emptyList()
    }
    val json = parseProjectJson(getAttributeNS(EXTENSION, local))
    supported(json.length() == 1 && json.has(STORED_SELECTIONS))
    if (groups.size > MAX_STORED_SELECTIONS) fail(ProjectIssue.LIMIT)
    val hosts = groups.entries.associate { (index, paths) -> paths.substringBefore(' ') to index }
    valid(hosts.size == groups.size)
    val items = json.readSelections(sources, oraGroupHosts = hosts)
    valid(items.oraGroupSelections { it in groups } == groups)
    return items
}

internal fun Element.putSelections(selections: List<RasterSelection>, groups: Map<Int, String>) {
    if (selections.isEmpty()) return
    val value = JSONObject().apply { putSelections(selections, oraGroups = groups) }
    setAttributeNS(EXTENSION, ORA_SELECTIONS, value.toString())
}
